package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.ValidatableResponse;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The columns the release before selling units reads are never read (plan PI9, L5), and since plan
 * PI10 never written: a row this release writes leaves them empty, and one it changes leaves them
 * stale. Each test makes them so for its own business. The cut-off and the delivery days of a
 * business are its first branch's since plan PI15: still written, and never read.
 */
@QuarkusTest
class LegacyColumnsUnreadApiTest {
  @Inject AgroalDataSource source;

  /** A product's old columns empty, as the release that stops writing them leaves them. */
  private static void empty(Connection c, long product) throws SQLException {
    TestSql.execute(c, "UPDATE product SET unit = NULL, price = NULL WHERE id = ?", product);
  }

  /** Another price and another unit's code than the product has. */
  private static void stale(Connection c, long product) throws SQLException {
    TestSql.execute(c, "UPDATE product SET unit = 'kg', price = 7 WHERE id = ?", product);
  }

  private static String ham() {
    return "{\"name\":\"Hamonado\"," + CatalogFixtures.inUnit("pack") + ",\"price\":120}";
  }

  private static void theProductIsShownAt(float price) {
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items.price", contains(price))
        .body("items.unit", contains("pack"))
        .body("items.fractional", contains(false))
        .body("items[0].sellingUnits.price", contains(price))
        .body("items[0].sellingUnits.unit", contains("pack"));
  }

  @Test
  @TestSecurity(
      user = "legacy-product",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "legacy-product")})
  void aProductAndTheBeforeOfItsAuditEntryAreReadFromItsBaseUnit() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "legacy-product");
      long ham = ProductUnitApiTest.created(ham());
      stale(c, ham);
      theProductIsShownAt(120.0f);
      CatalogFixtures.savePrice(ham, "135");
      assertEquals(
          List.of("price 120.00 -> 135.00"),
          AuditRows.changes(c, TestSql.id(AuditRows.last(c, tenant))));
      empty(c, ham);
      theProductIsShownAt(135.0f);
      empty(c, ham);
      ProductUnitApiTest.save(ham, "{\"name\":\"Ham\"," + CatalogFixtures.inUnit("pack") + "}")
          .then()
          .statusCode(200);
      assertEquals(
          List.of("name Hamonado -> Ham"),
          AuditRows.changes(c, TestSql.id(AuditRows.last(c, tenant))));
    }
  }

  @Test
  @TestSecurity(
      user = "legacy-unit-moved",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "legacy-unit-moved")})
  void aNewBaseUnitReachesTheSellingUnit() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestOwners.createBusiness(c, "legacy-unit-moved");
      long ham = ProductUnitApiTest.created(ham());
      ProductUnitApiTest.save(
              ham, "{\"name\":\"Hamonado\"," + CatalogFixtures.inUnit("kg") + "}")
          .then()
          .statusCode(200);
      assertEquals(List.of("kg 1 120.00 true"), SellingUnitFixtures.of(c, ham));
    }
  }

  /** A tier's list has the one product with these two prices, by the pack. */
  private static void theTierShows(long tier, float basePrice, Float tierPrice) {
    given()
        .basePath("")
        .get("/api/price-tiers/" + tier + "/prices")
        .then()
        .statusCode(200)
        .body("products.unit", contains("pack"))
        .body("products.basePrice", contains(basePrice))
        .body("products.tierPrice", contains(tierPrice));
  }

  @Test
  @TestSecurity(
      user = "legacy-tier",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "legacy-tier")})
  void aTiersListAndItsPricesAreTheSellingUnitsWhetherOrNotTheOldRowIsThere() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "legacy-tier");
      long ham = ProductUnitApiTest.created(ham());
      long base = SellingUnitFixtures.base(c, ham);
      long gold = SellingUnitFixtures.tier(c, tenant, "Gold");
      long silver = SellingUnitFixtures.tier(c, tenant, "Silver");
      stale(c, ham);
      SellingUnitFixtures.tierPrice(c, tenant, base, gold, "100");
      TestSql.execute(
          c,
          "INSERT INTO product_tier_price(tenant_id,product_id,price_tier_id,price) VALUES"
              + " (?,?,?,3)",
          tenant,
          ham,
          gold);
      // Silver's price has no row in the old table at all.
      SellingUnitFixtures.tierPrice(c, tenant, base, silver, "110");
      theTierShows(gold, 120.0f, 100.0f);
      theTierShows(silver, 120.0f, 110.0f);
      empty(c, ham);
      theTierShows(silver, 120.0f, 110.0f);

      // Cleared with no old row: the entry has the new row's price.
      String ofBase = "/api/products/" + ham + "/selling-units/" + base + "/tier-prices/";
      given().basePath("").delete(ofBase + silver).then().statusCode(204);
      theTierShows(silver, 120.0f, null);
      assertEquals("tier_price_cleared", AuditRows.last(c, tenant).get("action"));
      assertEquals(
          List.of("price 110.00 -> null"),
          AuditRows.changes(c, TestSql.id(AuditRows.last(c, tenant))));

      // Set with no old row: none is made.
      given()
          .basePath("")
          .contentType("application/json")
          .body("{\"price\":105}")
          .put(ofBase + silver)
          .then()
          .statusCode(200);
      assertEquals(
          List.of(base + " " + gold + " 100.00", base + " " + silver + " 105.00"),
          SellingUnitFixtures.tierPrices(c, ham));
      assertEquals(List.of(gold + " 3.00"), SellingUnitFixtures.legacyTierPrices(c, ham));
      // And cleared where the old row is stale: that one stays, and the entry has the new price.
      given().basePath("").delete(ofBase + gold).then().statusCode(204);
      assertEquals(
          List.of("price 100.00 -> null"),
          AuditRows.changes(c, TestSql.id(AuditRows.last(c, tenant))));
      assertEquals(
          List.of(base + " " + silver + " 105.00"), SellingUnitFixtures.tierPrices(c, ham));
      assertEquals(List.of(gold + " 3.00"), SellingUnitFixtures.legacyTierPrices(c, ham));
    }
  }

  /** A reseller's price list has the one product by the pack at this price. */
  private static void thePriceListShows(String token, float price) {
    SellingUnitCatalogApiTest.list(token)
        .body("products.unit", contains("pack"))
        .body("products.fractional", contains(false))
        .body("products[0].sellingUnits.price", contains(price));
  }

  @Test
  void thePriceListIsTheSellingUnitsPricesOnEveryTier() throws SQLException {
    CaseShop s;
    try (Connection c = source.getConnection()) {
      s = CaseShop.make(c, "legacy-list");
    }
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE product SET active = false WHERE id = ?", s.rice());
      SellingUnitFixtures.retire(c, s.crate());
      stale(c, s.ham());
      SellingUnitFixtures.tierPrice(c, s.tenant(), s.pack(), s.gold(), "100");
      thePriceListShows(s.rosa(), 100.0f);
      TestSql.execute(
          c,
          "INSERT INTO product_tier_price(tenant_id,product_id,price_tier_id,price) VALUES"
              + " (?,?,?,3)",
          s.tenant(),
          s.ham(),
          s.gold());
      thePriceListShows(s.rosa(), 100.0f);
      thePriceListShows(s.ben(), 120.0f);
      empty(c, s.ham());
      thePriceListShows(s.rosa(), 100.0f);
      empty(c, s.ham());
      thePriceListShows(s.ben(), 120.0f);
    }
  }

  /** One line by the pack at this price. */
  private static void theLineIs(ValidatableResponse view, float price) {
    view.body("lines.unit", contains("pack"))
        .body("lines.fractional", contains(false))
        .body("lines.price", contains(price))
        .body("total", is(price));
  }

  private static ValidatableResponse placed(String token, long sellingUnit) {
    return SellingUnitOrderingApiTest.place(token, SellingUnitOrderingApiTest.by(sellingUnit, "1"))
        .then()
        .statusCode(201);
  }

  private static ValidatableResponse accepted(String token, long quote) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body("{\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}")
        .post("/api/order/" + token + "/quotes/" + quote + "/accept")
        .then()
        .statusCode(201);
  }

  @Test
  @TestSecurity(
      user = "legacy-placement",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "legacy-placement")})
  void aPlacementAndEveryLineAlreadyWrittenAreReadFromTheNewHomes() throws SQLException {
    CaseShop s;
    try (Connection c = source.getConnection()) {
      s = CaseShop.make(c, "legacy-placement");
    }
    try (Connection c = source.getConnection()) {
      stale(c, s.ham());
      SellingUnitFixtures.tierPrice(c, s.tenant(), s.pack(), s.gold(), "100");
      theLineIs(placed(s.rosa(), s.pack()), 100.0f);
      TestSql.execute(
          c,
          "INSERT INTO product_tier_price(tenant_id,product_id,price_tier_id,price) VALUES"
              + " (?,?,?,3)",
          s.tenant(),
          s.ham(),
          s.gold());
      theLineIs(placed(s.rosa(), s.pack()), 100.0f);
      theLineIs(placed(s.ben(), s.pack()), 120.0f);
      empty(c, s.ham());
      theLineIs(placed(s.ben(), s.pack()), 120.0f);

      // What the release that stops writing leaves in the lines' own column.
      var order = placed(s.ben(), s.pack());
      long id = order.extract().jsonPath().getLong("id");
      TestSql.execute(c, "UPDATE order_line SET unit = 'kg' WHERE order_id = ?", id);
      theLineIs(given().basePath("").get("/api/orders/" + id).then().statusCode(200), 120.0f);
      long quote =
          SellingUnitQuoteApiTest.create(
                  s.base().ben(), SellingUnitOrderingApiTest.by(s.pack(), "1"))
              .then()
              .statusCode(201)
              .extract()
              .jsonPath()
              .getLong("id");
      given().basePath("").post("/api/quotes/" + quote + "/send").then().statusCode(200);
      TestSql.execute(c, "UPDATE quote_line SET unit = 'kg' WHERE quote_id = ?", quote);
      theLineIs(given().basePath("").get("/api/quotes/" + quote).then().statusCode(200), 120.0f);
      theLineIs(accepted(s.ben(), quote), 120.0f);
    }
  }

  // Plan PI15, A-S1: what dates an order is in BranchSettingsApiTest.
  @Test
  @TestSecurity(
      user = "legacy-calendar",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "legacy-calendar")})
  void aBusinessesCutoffAndDaysAreReadFromItsFirstBranch() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "legacy-calendar");
      BranchFixtures.calendar(c, BranchFixtures.first(c, tenant), "09:00", "{2,4}");
      given()
          .basePath("")
          .get("/api/settings")
          .then()
          .statusCode(200)
          .body("cutoff", is("09:00:00"))
          .body("deliveryDays", contains(2, 4));
      given()
          .basePath("")
          .get("/api/me")
          .then()
          .statusCode(200)
          .body("tenant.cutoff", is("09:00:00"))
          .body("tenant.deliveryDays", contains(2, 4));
      given()
          .basePath("")
          .contentType("application/json")
          .body("{\"restrictedDays\":[7]}")
          .put("/api/settings/order-window")
          .then()
          .statusCode(200)
          .body("cutoff", is("09:00:00"))
          .body("deliveryDays", contains(2, 4));
      given()
          .basePath("")
          .contentType("application/json")
          .body("{\"name\":\"Shop\",\"cutoff\":\"08:00\",\"deliveryDays\":[2,4]}")
          .put("/api/settings")
          .then()
          .statusCode(200);
      assertEquals(
          List.of("cutoff 09:00 -> 08:00"),
          AuditRows.changes(c, TestSql.id(AuditRows.last(c, tenant))).stream()
              .filter(change -> !change.startsWith("name "))
              .toList());
    }
  }
}
