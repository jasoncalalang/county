package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static ph.com.ridgewell.county.TestClock.manila;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.body;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.by;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.created;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.add;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.added;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.edit;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.priced;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.sellingUnit;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** What the audit log keeps of a change to a product's selling units (plan PI9, AU2). */
@QuarkusTest
class AuditSellingUnitApiTest {
  private static final Instant AT = manila("2026-12-24T10:15:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  /** A business with a product by the pack and a Case to sell it by. */
  record Shop(long tenant, long ham, long crate, long pack) {}

  private Shop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, subject);
      long crate = UnitFixtures.unit(c, tenant, "Case", false);
      long pack = UnitFixtures.seeded(c, tenant, "pack");
      return new Shop(tenant, created(body("Hamonado", by(pack), "0")), crate, pack);
    }
  }

  /** The entries after the one of the product's creation. */
  private List<Map<String, Object>> entries(Shop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      var all = AuditRows.entries(c, s.tenant());
      return all.subList(1, all.size());
    }
  }

  private List<String> changes(Map<String, Object> entry) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.changes(c, TestSql.id(entry));
    }
  }

  @Test
  @TestSecurity(
      user = "audit-selling-created",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-selling-created")})
  void aNewSellingUnitIsRecordedWithItsFourValuesAndListedWithItsProductAndUnit()
      throws SQLException {
    Shop s = shop("audit-selling-created");
    clock.pin(AT);
    long big = added(s.ham(), sellingUnit(s.crate(), "24", "2400"));
    var entries = entries(s);
    assertEquals(1, entries.size());
    var entry = entries.getFirst();
    assertEquals("selling_unit_created", entry.get("action"));
    assertEquals(s.ham(), AuditRows.id(entry, "product_id"));
    assertEquals(big, AuditRows.id(entry, "selling_unit_id"));
    assertEquals(AT, AuditRows.instant(entry.get("at")));
    assertEquals(
        List.of(
            "unit null -> Case",
            "contains null -> 24",
            "price null -> 2400.00",
            "active null -> true"),
        changes(entry));
    given()
        .basePath("")
        .get("/api/audit-log?area=catalog")
        .then()
        .statusCode(200)
        .body("items.action", contains("selling_unit_created", "product_created"))
        .body("items[0].productName", is("Hamonado"))
        .body("items[0].sellingUnitUnit", is("Case"))
        .body("items[0].unitName", nullValue())
        .body("items[0].changes.field", contains("unit", "contains", "price", "active"))
        .body("items[1].sellingUnitUnit", nullValue());

    // Refused ones write none.
    add(s.ham(), sellingUnit(s.crate(), "24", "2400")).then().statusCode(422);
    add(s.ham(), sellingUnit(s.pack(), "24", "2400")).then().statusCode(422);
    assertEquals(1, entries(s).size());
  }

  @Test
  @TestSecurity(
      user = "audit-selling-updated",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-selling-updated")})
  void aRepriceAndARetireAreRecordedWithTheChangedFieldOnlyAndTheSameValuesAreNot()
      throws SQLException {
    Shop s = shop("audit-selling-updated");
    long big = added(s.ham(), sellingUnit(s.crate(), "24", "2400"));
    clock.pin(AT);
    edit(s.ham(), big, priced("2400.00", true)).then().statusCode(200);
    assertEquals(1, entries(s).size());

    edit(s.ham(), big, priced("2500", true)).then().statusCode(200);
    edit(s.ham(), big, priced("2500", false)).then().statusCode(200);
    var entries = entries(s);
    assertEquals(3, entries.size());
    for (var entry : entries.subList(1, 3)) {
      assertEquals("selling_unit_updated", entry.get("action"));
      assertEquals(s.ham(), AuditRows.id(entry, "product_id"));
      assertEquals(big, AuditRows.id(entry, "selling_unit_id"));
      assertEquals(AT, AuditRows.instant(entry.get("at")));
    }
    assertEquals(List.of("price 2400.00 -> 2500.00"), changes(entries.get(1)));
    assertEquals(List.of("active true -> false"), changes(entries.get(2)));

    // Refused saves write none.
    long second = added(s.ham(), sellingUnit(s.crate(), "12", "1300"));
    edit(s.ham(), big, priced("2500", true)).then().statusCode(422);
    edit(s.ham(), second, priced("0", true)).then().statusCode(422);
    edit(s.ham(), 9_999_999, priced("5", true)).then().statusCode(404);
    assertEquals(4, entries(s).size());
  }

  @Test
  @TestSecurity(
      user = "audit-selling-tier",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-selling-tier")})
  void aTierPriceOfABiggerUnitIsRecordedWithThatUnit() throws SQLException {
    Shop s = shop("audit-selling-tier");
    long big = added(s.ham(), sellingUnit(s.crate(), "24", "2400"));
    long gold;
    try (Connection c = source.getConnection()) {
      gold = SellingUnitFixtures.tier(c, s.tenant(), "Gold");
    }
    SellingUnitTierPriceApiTest.set(s.ham(), big, gold, "2200").then().statusCode(200);
    SellingUnitTierPriceApiTest.set(s.ham(), big, gold, "2200.00").then().statusCode(200);
    SellingUnitTierPriceApiTest.clear(s.ham(), big, gold).then().statusCode(204);
    SellingUnitTierPriceApiTest.clear(s.ham(), big, gold).then().statusCode(204);
    SellingUnitTierPriceApiTest.set(s.ham(), big, gold, "0").then().statusCode(422);
    var entries = entries(s);
    assertEquals(
        List.of("selling_unit_created", "tier_price_set", "tier_price_cleared"),
        entries.stream().map(e -> e.get("action")).toList());
    for (var entry : entries.subList(1, 3)) {
      assertEquals(s.ham(), AuditRows.id(entry, "product_id"));
      assertEquals(big, AuditRows.id(entry, "selling_unit_id"));
      assertEquals(gold, AuditRows.id(entry, "price_tier_id"));
    }
    assertEquals(List.of("price null -> 2200.00"), changes(entries.get(1)));
    assertEquals(List.of("price 2200.00 -> null"), changes(entries.get(2)));
    given()
        .basePath("")
        .get("/api/audit-log?area=catalog")
        .then()
        .statusCode(200)
        .body("items[0].action", is("tier_price_cleared"))
        .body("items[0].productName", is("Hamonado"))
        .body("items[0].tierName", is("Gold"))
        .body("items[0].sellingUnitUnit", is("Case"));
  }
}
