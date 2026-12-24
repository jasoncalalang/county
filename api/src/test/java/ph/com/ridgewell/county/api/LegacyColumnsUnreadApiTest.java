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
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The columns the release before selling units reads are written and never read (plan PI9, L5): a
 * later release stops writing them, so after a rollback to this one they are stale, null or have no
 * row. Each test makes them so for its own business, with the triggers that would repair them off.
 */
@QuarkusTest
class LegacyColumnsUnreadApiTest {
  @Inject AgroalDataSource source;

  private static final Map<String, String> MIRRORS =
      Map.of(
          "product_fill_unit", "product",
          "product_copy_base", "product",
          "tier_price_mirror", "product_tier_price");

  private interface Step {
    void run(Connection c) throws SQLException;
  }

  private static void mirrors(Connection c, String state) throws SQLException {
    for (var mirror : MIRRORS.entrySet())
      TestSql.execute(
          c, "ALTER TABLE " + mirror.getValue() + " " + state + " TRIGGER " + mirror.getKey());
  }

  /** Runs a test with nothing keeping the old columns and the new tables equal. */
  private void unmirrored(Step step) throws SQLException {
    try (Connection c = source.getConnection()) {
      mirrors(c, "DISABLE");
      try {
        step.run(c);
      } finally {
        mirrors(c, "ENABLE");
      }
    }
  }

  /** Runs reads with a product's old columns empty, as the release that stops writing leaves them. */
  private static void emptied(Connection c, long product, Step reads) throws SQLException {
    var before = TestSql.one(c, "SELECT unit, price FROM product WHERE id = ?", product);
    for (String column : List.of("unit", "price"))
      TestSql.execute(c, "ALTER TABLE product ALTER COLUMN " + column + " DROP NOT NULL");
    try {
      TestSql.execute(c, "UPDATE product SET unit = NULL, price = NULL WHERE id = ?", product);
      reads.run(c);
    } finally {
      TestSql.execute(
          c,
          "UPDATE product SET unit = ?, price = ? WHERE id = ?",
          before.get("unit"),
          before.get("price"),
          product);
      for (String column : List.of("unit", "price"))
        TestSql.execute(c, "ALTER TABLE product ALTER COLUMN " + column + " SET NOT NULL");
    }
  }

  /** Another price and another unit's code than the product has. */
  private static void stale(Connection c, long product) throws SQLException {
    TestSql.execute(c, "UPDATE product SET unit = 'kg', price = 7 WHERE id = ?", product);
  }

  private static String ham(String price) {
    return "{\"name\":\"Hamonado\",\"unit\":\"pack\",\"price\":" + price + "}";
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
    unmirrored(
        c -> {
          long tenant = TestOwners.createBusiness(c, "legacy-product");
          long ham = ProductUnitApiTest.created(ham("120"));
          stale(c, ham);
          theProductIsShownAt(120.0f);
          ProductUnitApiTest.save(ham, ham("135")).then().statusCode(200);
          assertEquals(
              List.of("price 120.00 -> 135.00"),
              AuditRows.changes(c, TestSql.id(AuditRows.last(c, tenant))));
          emptied(c, ham, empty -> theProductIsShownAt(135.0f));
          emptied(
              c,
              ham,
              empty -> {
                ProductUnitApiTest.save(ham, ham("140")).then().statusCode(200);
                assertEquals(
                    List.of("price 135.00 -> 140.00"),
                    AuditRows.changes(empty, TestSql.id(AuditRows.last(empty, tenant))));
              });
        });
  }

  @Test
  @TestSecurity(
      user = "legacy-unit-moved",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "legacy-unit-moved")})
  void aNewBaseUnitReachesTheSellingUnitWithNoHelpFromTheMirrors() throws SQLException {
    unmirrored(
        c -> {
          TestOwners.createBusiness(c, "legacy-unit-moved");
          long ham = ProductUnitApiTest.created(ham("120"));
          ProductUnitApiTest.save(ham, ham("99").replace("pack", "kg")).then().statusCode(200);
          assertEquals(List.of("kg 1 99.00 true"), SellingUnitFixtures.of(c, ham));
        });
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
    unmirrored(
        c -> {
          long tenant = TestOwners.createBusiness(c, "legacy-tier");
          long ham = ProductUnitApiTest.created(ham("120"));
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
          emptied(c, ham, empty -> theTierShows(silver, 120.0f, 110.0f));

          // Cleared with no old row: the entry has the new row's price.
          String ofProduct = "/api/products/" + ham + "/tier-prices/" + silver;
          given().basePath("").delete(ofProduct).then().statusCode(204);
          theTierShows(silver, 120.0f, null);
          assertEquals("tier_price_cleared", AuditRows.last(c, tenant).get("action"));
          assertEquals(
              List.of("price 110.00 -> null"),
              AuditRows.changes(c, TestSql.id(AuditRows.last(c, tenant))));

          // Set with no old row, by the product's path and by the selling unit's: both then have it.
          String ofBase = "/api/products/" + ham + "/selling-units/" + base + "/tier-prices/" + silver;
          for (String path : List.of(ofProduct, ofBase)) {
            TestSql.execute(c, "DELETE FROM product_tier_price WHERE price_tier_id = ?", silver);
            given()
                .basePath("")
                .contentType("application/json")
                .body("{\"price\":105}")
                .put(path)
                .then()
                .statusCode(200);
            assertEquals(
                List.of(base + " " + gold + " 100.00", base + " " + silver + " 105.00"),
                SellingUnitFixtures.tierPrices(c, ham));
            assertEquals(
                List.of(gold + " 3.00", silver + " 105.00"),
                SellingUnitFixtures.legacyTierPrices(c, ham));
          }
          // And cleared where the old row is stale: both are gone, and the entry has the new price.
          given()
              .basePath("")
              .delete("/api/products/" + ham + "/tier-prices/" + gold)
              .then()
              .statusCode(204);
          assertEquals(
              List.of("price 100.00 -> null"),
              AuditRows.changes(c, TestSql.id(AuditRows.last(c, tenant))));
          assertEquals(
              List.of(silver + " 105.00"), SellingUnitFixtures.legacyTierPrices(c, ham));
        });
  }

  /** A reseller's price list has the one product by the pack at this price. */
  private static void thePriceListShows(String token, float price) {
    SellingUnitCatalogApiTest.list(token)
        .body("products.unit", contains("pack"))
        .body("products.fractional", contains(false))
        .body("products.price", contains(price))
        .body("products[0].sellingUnits.price", contains(price));
  }

  @Test
  void thePriceListIsTheSellingUnitsPricesOnEveryTier() throws SQLException {
    CaseShop s;
    try (Connection c = source.getConnection()) {
      s = CaseShop.make(c, "legacy-list");
    }
    unmirrored(
        c -> {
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
          emptied(c, s.ham(), empty -> thePriceListShows(s.rosa(), 100.0f));
          emptied(c, s.ham(), empty -> thePriceListShows(s.ben(), 120.0f));
        });
  }

  /** One line by the pack at this price. */
  private static void theLineIs(ValidatableResponse view, float price) {
    view.body("lines.unit", contains("pack"))
        .body("lines.fractional", contains(false))
        .body("lines.price", contains(price))
        .body("total", is(price));
  }

  private static ValidatableResponse placed(String token, long product) {
    return SellingUnitOrderingApiTest.place(token, SellingUnitOrderingApiTest.of(product, "1"))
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
    unmirrored(
        c -> {
          stale(c, s.ham());
          SellingUnitFixtures.tierPrice(c, s.tenant(), s.pack(), s.gold(), "100");
          theLineIs(placed(s.rosa(), s.ham()), 100.0f);
          TestSql.execute(
              c,
              "INSERT INTO product_tier_price(tenant_id,product_id,price_tier_id,price) VALUES"
                  + " (?,?,?,3)",
              s.tenant(),
              s.ham(),
              s.gold());
          theLineIs(placed(s.rosa(), s.ham()), 100.0f);
          theLineIs(placed(s.ben(), s.ham()), 120.0f);
          emptied(c, s.ham(), empty -> theLineIs(placed(s.ben(), s.ham()), 120.0f));

          // What the release that stops writing leaves in the lines' own column.
          var order = placed(s.ben(), s.ham());
          long id = order.extract().jsonPath().getLong("id");
          TestSql.execute(c, "UPDATE order_line SET unit = 'kg' WHERE order_id = ?", id);
          theLineIs(given().basePath("").get("/api/orders/" + id).then().statusCode(200), 120.0f);
          long quote =
              SellingUnitQuoteApiTest.create(
                      s.base().ben(), SellingUnitOrderingApiTest.of(s.ham(), "1"))
                  .then()
                  .statusCode(201)
                  .extract()
                  .jsonPath()
                  .getLong("id");
          given().basePath("").post("/api/quotes/" + quote + "/send").then().statusCode(200);
          TestSql.execute(c, "UPDATE quote_line SET unit = 'kg' WHERE quote_id = ?", quote);
          theLineIs(given().basePath("").get("/api/quotes/" + quote).then().statusCode(200), 120.0f);
          theLineIs(accepted(s.ben(), quote), 120.0f);
        });
  }

  /** Runs with the lines of one parent holding no code, as the release that stops writing leaves. */
  private static void withoutCode(Connection c, String table, String parent, long id, Step step)
      throws SQLException {
    TestSql.execute(c, "ALTER TABLE " + table + " ALTER COLUMN unit DROP NOT NULL");
    try {
      TestSql.execute(c, "UPDATE " + table + " SET unit = NULL WHERE " + parent + " = ?", id);
      step.run(c);
    } finally {
      TestSql.execute(c, "UPDATE " + table + " SET unit = 'pack' WHERE unit IS NULL");
      TestSql.execute(c, "ALTER TABLE " + table + " ALTER COLUMN unit SET NOT NULL");
    }
  }

  private static List<Object> codes(Connection c, String table, String parent, long id)
      throws SQLException {
    return TestSql.rows(
            c, "SELECT unit FROM " + table + " WHERE " + parent + " = ? ORDER BY id", id)
        .stream()
        .map(row -> row.get("unit"))
        .toList();
  }

  @Test
  @TestSecurity(
      user = "legacy-copied",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "legacy-copied")})
  void aLineCopiedFromAnotherHasTheCodeOfItsUnitAndNotTheOtherLinesCode() throws SQLException {
    try (Connection c = source.getConnection()) {
      CaseShop s = CaseShop.make(c, "legacy-copied");
      String[] lines = {
        SellingUnitOrderingApiTest.by(s.pack(), "5"),
        SellingUnitOrderingApiTest.by(s.crate(), "2"),
        SellingUnitOrderingApiTest.by(s.kg(), "0.5")
      };
      var expected = List.<Object>of("pack", "pc", "kg");
      long quote =
          SellingUnitQuoteApiTest.create(s.base().ben(), lines)
              .then()
              .statusCode(201)
              .extract()
              .jsonPath()
              .getLong("id");
      given().basePath("").post("/api/quotes/" + quote + "/send").then().statusCode(200);
      withoutCode(
          c,
          "quote_line",
          "quote_id",
          quote,
          empty -> {
            long order = accepted(s.ben(), quote).extract().jsonPath().getLong("id");
            assertEquals(expected, codes(empty, "order_line", "order_id", order));
          });

      long order = SellingUnitOrderingApiTest.placed(s.ben(), lines);
      TestSql.execute(
          c, "UPDATE sales_order SET status = 'delivered', delivered_at = now() WHERE id = ?", order);
      withoutCode(
          c,
          "order_line",
          "order_id",
          order,
          empty -> {
            long report =
                DiscrepancyFixtures.fileAsOwner(
                        order,
                        DiscrepancyFixtures.body(
                            SellingUnitDiscrepancyApiTest.by(s.pack(), "1"),
                            SellingUnitDiscrepancyApiTest.by(s.crate(), "1"),
                            SellingUnitDiscrepancyApiTest.by(s.kg(), "0.1")))
                    .then()
                    .statusCode(201)
                    .extract()
                    .jsonPath()
                    .getLong("id");
            assertEquals(expected, codes(empty, "discrepancy_line", "report_id", report));
          });
    }
  }
}
