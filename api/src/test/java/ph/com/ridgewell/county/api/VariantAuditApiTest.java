package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.VariantApiTest.create;
import static ph.com.ridgewell.county.api.VariantApiTest.newVariant;
import static ph.com.ridgewell.county.api.VariantApiTest.save;
import static ph.com.ridgewell.county.api.VariantApiTest.variant;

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

/** What the audit log keeps of a product's variants (plan PI10, AU1, AU2 and AU4). */
@QuarkusTest
class VariantAuditApiTest {
  private static final Instant AT = manila("2026-12-24T10:15:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private SizeShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return SizeShop.make(c, subject);
    }
  }

  private List<Map<String, Object>> entries(SizeShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.entries(c, s.tenant());
    }
  }

  private List<String> changes(Map<String, Object> entry) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.changes(c, TestSql.id(entry));
    }
  }

  // AU1
  @Test
  @TestSecurity(
      user = "variant-audit-created",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-audit-created")})
  void aNewVariantIsRecordedWithItsLabelItsPriceAndItsProduct() throws SQLException {
    SizeShop s = shop("variant-audit-created");
    clock.pin(AT);
    long added =
        create(s.ham(), newVariant("1 kg", "430"))
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    var entries = entries(s);
    assertEquals(1, entries.size());
    var entry = entries.getFirst();
    assertEquals("variant_created", entry.get("action"));
    assertEquals(s.ham(), AuditRows.id(entry, "product_id"));
    assertEquals(added, AuditRows.id(entry, "variant_id"));
    assertEquals(AT, AuditRows.instant(entry.get("at")));
    try (Connection c = source.getConnection()) {
      assertEquals(AuditRows.owner(c, s.tenant()), AuditRows.id(entry, "actor_user_id"));
    }
    assertEquals(
        List.of("label null -> 1 kg", "price null -> 430.00", "active null -> true"),
        changes(entry));
    given()
        .basePath("")
        .get("/api/audit-log?area=catalog")
        .then()
        .statusCode(200)
        .body("items.action", contains("variant_created"))
        .body("items[0].productName", is(name(s.ham())))
        .body("items[0].variantLabel", is("1 kg"))
        .body("items[0].sellingUnitUnit", nullValue())
        .body("items[0].changes.field", contains("label", "price", "active"));

    // Refused ones write none.
    create(s.ham(), newVariant("1 KG", "430")).then().statusCode(409);
    create(s.ham(), newVariant("", "430")).then().statusCode(422);
    create(9_999_999, newVariant("2 kg", "430")).then().statusCode(404);
    assertEquals(1, entries(s).size());
  }

  // AU2
  @Test
  @TestSecurity(
      user = "variant-audit-saved",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-audit-saved")})
  void aSavedVariantIsRecordedWithTheChangedFieldsOnlyAndTheSameValuesAreNot()
      throws SQLException {
    SizeShop s = shop("variant-audit-saved");
    clock.pin(AT);
    save(s.ham(), s.large(), variant(" 500 g ", true)).then().statusCode(200);
    assertEquals(List.of(), entries(s));
    save(s.ham(), s.large(), variant("Half kilo", true)).then().statusCode(200);
    save(s.ham(), s.large(), variant("Half kilo", false)).then().statusCode(200);
    var entries = entries(s);
    assertEquals(2, entries.size());
    for (var entry : entries) {
      assertEquals("variant_updated", entry.get("action"));
      assertEquals(s.ham(), AuditRows.id(entry, "product_id"));
      assertEquals(s.large(), AuditRows.id(entry, "variant_id"));
      assertEquals(AT, AuditRows.instant(entry.get("at")));
    }
    assertEquals(List.of("label 500 g -> Half kilo"), changes(entries.get(0)));
    assertEquals(List.of("active true -> false"), changes(entries.get(1)));

    // Refused saves write none.
    save(s.ham(), s.large(), variant("", true)).then().statusCode(422);
    save(s.ham(), s.large(), "{\"label\":\"500 g\"}").then().statusCode(422);
    save(s.ham(), s.large(), variant("250 g", true)).then().statusCode(409);
    save(s.ham(), 9_999_999, variant("1 kg", true)).then().statusCode(404);
    assertEquals(2, entries(s).size());
  }

  // AU4
  @Test
  @TestSecurity(
      user = "variant-audit-prices",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-audit-prices")})
  void aPriceChangeOfASellingUnitAndOnATierShowsWhichVariantItIsOf() throws SQLException {
    SizeShop s = shop("variant-audit-prices");
    SellingUnitApiTest.edit(s.ham(), s.largePack(), SellingUnitApiTest.priced("230", true))
        .then()
        .statusCode(200);
    SellingUnitTierPriceApiTest.set(s.ham(), s.largePack(), s.gold(), "200")
        .then()
        .statusCode(200);
    SellingUnitTierPriceApiTest.clear(s.ham(), s.largePack(), s.gold()).then().statusCode(204);
    SellingUnitTierPriceApiTest.set(s.rice(), s.kg(), s.gold(), "90").then().statusCode(200);
    save(s.ham(), s.large(), variant("Half kilo", true)).then().statusCode(200);
    given()
        .basePath("")
        .get("/api/audit-log?area=catalog")
        .then()
        .statusCode(200)
        .body(
            "items.action",
            contains(
                "variant_updated",
                "tier_price_set",
                "tier_price_cleared",
                "tier_price_set",
                "selling_unit_updated"))
        .body(
            "items.variantLabel",
            contains("Half kilo", "", "Half kilo", "Half kilo", "Half kilo"))
        .body("items.sellingUnitUnit", contains(null, "kg", "pack", "pack", "pack"));
  }

  private String name(long product) throws SQLException {
    try (Connection c = source.getConnection()) {
      return (String) TestSql.one(c, "SELECT name FROM product WHERE id = ?", product).get("name");
    }
  }
}
