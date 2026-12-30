package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.CatalogFixtures.basePath;
import static ph.com.ridgewell.county.api.CatalogFixtures.inUnit;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/**
 * What the owner's catalog changes record (plan PI6, C1 to C5, G3): one entry per change that
 * changed a stored value, by the caller, at the pinned time, with the fields that differ; none for
 * a save that changes nothing or is refused.
 */
@QuarkusTest
class AuditCatalogApiTest {
  private static final Instant AT = manila("2026-12-23T10:15:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private static RequestSpecification api() {
    return given().basePath("").contentType("application/json");
  }

  private DiscrepancyFixtures.Shop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return DiscrepancyFixtures.shop(c, subject);
    }
  }

  private List<Map<String, Object>> entries(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.entries(c, tenant);
    }
  }

  private List<String> changes(Map<String, Object> entry) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.changes(c, TestSql.id(entry));
    }
  }

  private long owner(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.owner(c, tenant);
    }
  }

  static Instant at(Map<String, Object> entry) {
    Object at = entry.get("at");
    return at instanceof Timestamp t ? t.toInstant() : ((OffsetDateTime) at).toInstant();
  }

  private static Response putProduct(long id, String body) {
    return api().body(body).put("/api/products/" + id);
  }

  @Test
  @TestSecurity(
      user = "audit-product-created",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-product-created")})
  void creatingAProductRecordsItsFiveValuesByTheCallerAtThePinnedTime() throws SQLException {
    var shop = shop("audit-product-created");
    clock.pin(AT);
    long id =
        api()
            .body(
                "{\"name\":\"Longganisa\"," + inUnit("kg") + ",\"price\":95.5,\"active\":false,"
                    + "\"minOrderQuantity\":1.5}")
            .post("/api/products")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    assertEquals(1, entries(shop.tenant()).size());
    var entry = entries(shop.tenant()).getFirst();
    assertEquals("product_created", entry.get("action"));
    assertEquals(owner(shop.tenant()), AuditRows.id(entry, "actor_user_id"));
    assertEquals(AT, at(entry));
    assertEquals(id, AuditRows.id(entry, "product_id"));
    assertEquals(
        List.of(
            "name null -> Longganisa",
            "unit null -> kg",
            "price null -> 95.50",
            "active null -> false",
            "min_order_quantity null -> 1.5"),
        changes(entry));
  }

  // Plan PI13, A8
  @Test
  @TestSecurity(
      user = "audit-not-for-sale",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-not-for-sale")})
  void creatingAProductNotForSaleIsRecordedAsEveryProductAndWithNoPrice() throws SQLException {
    var shop = shop("audit-not-for-sale");
    clock.pin(AT);
    long id =
        api()
            .body("{\"name\":\"Flour\"," + inUnit("kg") + "}")
            .post("/api/products/not-for-sale")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    var entry = entries(shop.tenant()).getFirst();
    assertEquals(1, entries(shop.tenant()).size());
    assertEquals("product_created", entry.get("action"));
    assertEquals(owner(shop.tenant()), AuditRows.id(entry, "actor_user_id"));
    assertEquals(AT, at(entry));
    assertEquals(id, AuditRows.id(entry, "product_id"));
    assertEquals(
        List.of(
            "name null -> Flour",
            "unit null -> kg",
            "active null -> true",
            "min_order_quantity null -> 0"),
        changes(entry));
  }

  @Test
  @TestSecurity(
      user = "audit-product-updated",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-product-updated")})
  void savingAProductRecordsOnlyTheFieldsThatDifferAndTheSameSaveAgainNothing()
      throws SQLException {
    var shop = shop("audit-product-updated");
    clock.pin(AT);
    String body = "{\"name\":\"Hamonado\"," + inUnit("pack") + ",\"minOrderQuantity\":5}";
    putProduct(shop.ham(), body).then().statusCode(200);
    putProduct(shop.ham(), body).then().statusCode(200);
    putProduct(shop.ham(), body.replace("5}", "5.000}"))
        .then()
        .statusCode(200);
    var entries = entries(shop.tenant());
    assertEquals(1, entries.size());
    assertEquals("product_updated", entries.getFirst().get("action"));
    assertEquals(shop.ham(), AuditRows.id(entries.getFirst(), "product_id"));
    assertEquals(AT, at(entries.getFirst()));
    assertEquals(List.of("min_order_quantity 0 -> 5"), changes(entries.getFirst()));

    putProduct(
            shop.ham(),
            "{\"name\":\"Hamonado Special\"," + inUnit("kg") + ",\"active\":false,"
                + "\"minOrderQuantity\":2}")
        .then()
        .statusCode(200);
    assertEquals(2, entries(shop.tenant()).size());
    var second = entries(shop.tenant()).getLast();
    assertEquals(
        List.of(
            "name Hamonado -> Hamonado Special",
            "unit pack -> kg",
            "active true -> false",
            "min_order_quantity 5 -> 2"),
        changes(second));
  }

  @Test
  @TestSecurity(
      user = "audit-product-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-product-refused")})
  void aRefusedProductSaveRecordsNothing() throws SQLException {
    var shop = shop("audit-product-refused");
    // 422 at the boundary, and 422 from the service's own rule.
    putProduct(shop.ham(), "{\"name\":\" \"," + inUnit("pack") + "}")
        .then()
        .statusCode(422);
    putProduct(
            shop.ham(),
            "{\"name\":\"Hamonado\"," + inUnit("pack") + ",\"minOrderQuantity\":1.5}")
        .then()
        .statusCode(422);
    // 409: the name of another active product.
    putProduct(shop.ham(), "{\"name\":\"Rice\"," + inUnit("pack") + "}")
        .then()
        .statusCode(409);
    api()
        .body("{\"name\":\"Rice\"," + inUnit("kg") + ",\"price\":130}")
        .post("/api/products")
        .then()
        .statusCode(409);
    // 409: the unit of a product that has been ordered.
    try (Connection c = source.getConnection()) {
      DiscrepancyFixtures.order(c, shop, shop.rosa(), "placed", DiscrepancyFixtures.rice(shop, "2"));
    }
    putProduct(shop.rice(), "{\"name\":\"Rice\"," + inUnit("pc") + "}")
        .then()
        .statusCode(409);
    // 404: no such product.
    putProduct(Long.MAX_VALUE, "{\"name\":\"Ghost\"," + inUnit("pack") + "}")
        .then()
        .statusCode(404);
    assertEquals(List.of(), entries(shop.tenant()));

    putProduct(shop.rice(), "{\"name\":\"Red rice\"," + inUnit("kg") + "}")
        .then()
        .statusCode(200);
    assertEquals(1, entries(shop.tenant()).size());
  }

  @Test
  @TestSecurity(
      user = "audit-product-forged",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-product-forged")})
  void anActorTenantOrTimeNamedInTheRequestChangesNothingInTheEntry() throws SQLException {
    var shop = shop("audit-product-forged");
    var other = shop("audit-product-forged-other");
    clock.pin(AT);
    api()
        .header("X-Actor", owner(other.tenant()))
        .body(
            "{\"name\":\"Hamonado\"," + inUnit("pack") + ",\"minOrderQuantity\":5,\"actorUserId\":"
                + owner(other.tenant())
                + ",\"tenantId\":"
                + other.tenant()
                + ",\"at\":\"2020-01-01T00:00:00Z\"}")
        .put("/api/products/" + shop.ham())
        .then()
        .statusCode(200);
    assertEquals(1, entries(shop.tenant()).size());
    var entry = entries(shop.tenant()).getFirst();
    assertEquals(owner(shop.tenant()), AuditRows.id(entry, "actor_user_id"));
    assertEquals(AT, at(entry));
    assertEquals(List.of("min_order_quantity 0 -> 5"), changes(entry));
    assertEquals(List.of(), entries(other.tenant()));
  }

  private long tier(long tenant, String name, boolean active) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.id(
          TestSql.one(
              c,
              "INSERT INTO price_tier(tenant_id,name,active) VALUES (?,?,?) RETURNING id",
              tenant,
              name,
              active));
    }
  }

  private static Response putTier(long id, String body) {
    return api().body(body).put("/api/price-tiers/" + id);
  }

  @Test
  @TestSecurity(
      user = "audit-tier",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-tier")})
  void creatingAndSavingATierRecordsItsNameAndActiveAsTheyChange() throws SQLException {
    var shop = shop("audit-tier");
    clock.pin(AT);
    long gold =
        api()
            .body("{\"name\":\"Gold\"}")
            .post("/api/price-tiers")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    putTier(gold, "{\"name\":\"Gold\"}").then().statusCode(200);
    putTier(gold, "{\"name\":\"Gold\",\"active\":true}").then().statusCode(200);
    putTier(gold, "{\"name\":\"Platinum\",\"active\":false}").then().statusCode(200);
    putTier(gold, "{\"name\":\"Platinum\"}").then().statusCode(200);
    var entries = entries(shop.tenant());
    assertEquals(2, entries.size());
    assertEquals("price_tier_created", entries.get(0).get("action"));
    assertEquals(gold, AuditRows.id(entries.get(0), "price_tier_id"));
    assertEquals(owner(shop.tenant()), AuditRows.id(entries.get(0), "actor_user_id"));
    assertEquals(AT, at(entries.get(0)));
    assertEquals(List.of("name null -> Gold", "active null -> true"), changes(entries.get(0)));
    assertEquals("price_tier_updated", entries.get(1).get("action"));
    assertEquals(gold, AuditRows.id(entries.get(1), "price_tier_id"));
    assertEquals(
        List.of("name Gold -> Platinum", "active true -> false"), changes(entries.get(1)));
  }

  @Test
  @TestSecurity(
      user = "audit-tier-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-tier-refused")})
  void aRefusedTierSaveRecordsNothing() throws SQLException {
    var shop = shop("audit-tier-refused");
    long gold = tier(shop.tenant(), "Gold", true);
    long silver = tier(shop.tenant(), "Silver", true);
    putTier(gold, "{\"name\":\" \"}").then().statusCode(422);
    putTier(gold, "{\"name\":\"Silver\"}").then().statusCode(409);
    api().body("{\"name\":\"Silver\"}").post("/api/price-tiers").then().statusCode(409);
    putTier(Long.MAX_VALUE, "{\"name\":\"Ghost\"}").then().statusCode(404);
    assertEquals(List.of(), entries(shop.tenant()));

    putTier(silver, "{\"name\":\"Bronze\"}").then().statusCode(200);
    assertEquals(List.of("price_tier_updated"), actions(shop.tenant()));
  }

  private List<String> actions(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.actions(c, tenant);
    }
  }

  private static Response setTierPrice(long product, long tier, String price) {
    return api()
        .body("{\"price\":" + price + "}")
        .put(basePath(product) + "/tier-prices/" + tier);
  }

  private static Response clearTierPrice(long product, long tier) {
    return api().delete(basePath(product) + "/tier-prices/" + tier);
  }

  @Test
  @TestSecurity(
      user = "audit-tier-price",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-tier-price")})
  void aTierPriceRecordsItsPriceFromAndToNothingWithTheProductAndTheTier() throws SQLException {
    var shop = shop("audit-tier-price");
    long gold = tier(shop.tenant(), "Gold", true);
    clock.pin(AT);
    setTierPrice(shop.ham(), gold, "100").then().statusCode(200);
    setTierPrice(shop.ham(), gold, "95").then().statusCode(200);
    setTierPrice(shop.ham(), gold, "95.00").then().statusCode(200);
    clearTierPrice(shop.ham(), gold).then().statusCode(204);
    clearTierPrice(shop.ham(), gold).then().statusCode(204);
    clearTierPrice(shop.rice(), gold).then().statusCode(204);
    var entries = entries(shop.tenant());
    assertEquals(
        List.of("tier_price_set", "tier_price_set", "tier_price_cleared"), actions(shop.tenant()));
    for (var entry : entries) {
      assertEquals(shop.ham(), AuditRows.id(entry, "product_id"));
      assertEquals(gold, AuditRows.id(entry, "price_tier_id"));
      assertEquals(owner(shop.tenant()), AuditRows.id(entry, "actor_user_id"));
      assertEquals(AT, at(entry));
    }
    assertEquals(List.of("price null -> 100.00"), changes(entries.get(0)));
    assertEquals(List.of("price 100.00 -> 95.00"), changes(entries.get(1)));
    assertEquals(List.of("price 95.00 -> null"), changes(entries.get(2)));
  }

  @Test
  @TestSecurity(
      user = "audit-tier-price-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-tier-price-refused")})
  void aRefusedTierPriceRecordsNothing() throws SQLException {
    var shop = shop("audit-tier-price-refused");
    long gold = tier(shop.tenant(), "Gold", true);
    setTierPrice(shop.ham(), gold, "0").then().statusCode(422);
    setTierPrice(shop.ham(), Long.MAX_VALUE, "100").then().statusCode(404);
    String unknown =
        basePath(shop.ham()).replace("products/" + shop.ham(), "products/" + Long.MAX_VALUE)
            + "/tier-prices/"
            + gold;
    api().body("{\"price\":100}").put(unknown).then().statusCode(404);
    clearTierPrice(shop.ham(), Long.MAX_VALUE).then().statusCode(404);
    api().delete(unknown).then().statusCode(404);
    assertEquals(List.of(), entries(shop.tenant()));

    setTierPrice(shop.ham(), gold, "100").then().statusCode(200);
    assertEquals(List.of("tier_price_set"), actions(shop.tenant()));
  }

  private static Response putResellerTier(long reseller, String tier) {
    return api()
        .body("{\"priceTierId\":" + tier + "}")
        .put("/api/resellers/" + reseller + "/price-tier");
  }

  @Test
  @TestSecurity(
      user = "audit-reseller-tier",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-reseller-tier")})
  void aResellersTierRecordsTheTierNamesAndNothingForTheSameTier() throws SQLException {
    var shop = shop("audit-reseller-tier");
    long gold = tier(shop.tenant(), "Gold", true);
    long silver = tier(shop.tenant(), "Silver", true);
    long old = tier(shop.tenant(), "Old", false);
    clock.pin(AT);
    putResellerTier(shop.rosa(), String.valueOf(gold)).then().statusCode(200);
    putResellerTier(shop.rosa(), String.valueOf(gold)).then().statusCode(200);
    putResellerTier(shop.rosa(), String.valueOf(silver)).then().statusCode(200);
    putResellerTier(shop.rosa(), String.valueOf(old)).then().statusCode(422);
    putResellerTier(shop.rosa(), "null").then().statusCode(200);
    putResellerTier(shop.rosa(), "null").then().statusCode(200);
    putResellerTier(Long.MAX_VALUE, String.valueOf(gold)).then().statusCode(404);
    // The owner retires Gold, which leaves Rosa on it, and opens a new tier of the same name.
    putResellerTier(shop.rosa(), String.valueOf(gold)).then().statusCode(200);
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE price_tier SET active = false WHERE id = ?", gold);
    }
    long newGold = tier(shop.tenant(), "Gold", true);
    putResellerTier(shop.rosa(), String.valueOf(newGold))
        .then()
        .statusCode(200)
        .body("priceTierId", is((int) newGold));
    var entries = entries(shop.tenant());
    assertEquals(
        List.of(
            "reseller_tier_changed",
            "reseller_tier_changed",
            "reseller_tier_changed",
            "reseller_tier_changed",
            "reseller_tier_changed"),
        actions(shop.tenant()),
        "the move to another tier of the same name wrote no entry");
    for (var entry : entries) {
      assertEquals(shop.rosa(), AuditRows.id(entry, "reseller_id"));
      assertEquals(owner(shop.tenant()), AuditRows.id(entry, "actor_user_id"));
      assertEquals(AT, at(entry));
    }
    assertEquals(List.of("price_tier null -> Gold"), changes(entries.get(0)));
    assertEquals(List.of("price_tier Gold -> Silver"), changes(entries.get(1)));
    assertEquals(List.of("price_tier Silver -> null"), changes(entries.get(2)));
    assertEquals(List.of("price_tier null -> Gold"), changes(entries.get(3)));
    assertEquals(List.of("price_tier Gold -> Gold"), changes(entries.get(4)));
  }
}
