package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static ph.com.ridgewell.county.api.ReportFixtures.Line;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What the releases before the selling units write on the new schema (ADR 0009, plan PI9 M6): a
 * product with one price, a tier price of a product, and lines that name only a product. The
 * triggers carry each to the selling units. And this release's own writes beside them (M7).
 */
@QuarkusTest
class PreviousReleaseCatalogWritesTest {
  @Inject AgroalDataSource source;

  @BeforeEach
  void theSchemaHasSellingUnits() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "selling_unit");
    }
  }

  private static long business(Connection c) throws SQLException {
    return TestOwners.createBusiness(c, "selling-shim-" + UUID.randomUUID());
  }

  @Test
  void aProductInsertedAloneHasItsBaseUnitAtItsPriceOnceItIsCommitted() throws SQLException {
    try (Connection c = source.getConnection()) {
      c.setAutoCommit(false);
      long tenant = business(c);
      long ham = ReportFixtures.product(c, tenant, "Hamonado", "pack", "120");
      TestSql.execute(c, "UPDATE product SET price = 130, unit = 'kg' WHERE id = ?", ham);
      c.commit();
      assertEquals(List.of("kg 1 130.00 true"), SellingUnitFixtures.of(c, ham));
      c.commit();
    }
  }

  @Test
  void fiveHundredProductsOfOneImportEachHaveABaseUnit() throws SQLException {
    try (Connection c = source.getConnection()) {
      c.setAutoCommit(false);
      long tenant = business(c);
      TestSql.execute(
          c,
          "INSERT INTO product(tenant_id,name,unit,price) SELECT ?, 'Product ' || n, 'pack', n"
              + " FROM generate_series(1,500) n",
          tenant);
      c.commit();
      assertEquals(
          500L,
          TestSql.one(
                  c,
                  "SELECT count(*) AS n FROM product p JOIN product_variant v ON v.product_id ="
                      + " p.id JOIN selling_unit s ON s.variant_id = v.id AND s.contains = 1 AND"
                      + " s.price = p.price AND s.unit_id = p.unit_id WHERE p.tenant_id = ?",
                  tenant)
              .get("n"));
      c.commit();
    }
  }

  @Test
  void anUpdateOfThePriceOrTheUnitMovesTheBaseUnits() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = business(c);
      long ham = ReportFixtures.product(c, tenant, "Hamonado", "pack", "120");
      long crate = UnitFixtures.unit(c, tenant, "Case", false);
      TestSql.execute(c, "UPDATE product SET unit = 'pc', price = 6 WHERE id = ?", ham);
      assertEquals(List.of("pc 1 6.00 true"), SellingUnitFixtures.of(c, ham));
      SellingUnitFixtures.bigger(c, ham, crate, 24, "2400");
      TestSql.execute(c, "UPDATE product SET unit = 'pc', price = 7 WHERE id = ?", ham);
      assertEquals(List.of("pc 1 7.00 true", "Case 24 2400.00 true"), SellingUnitFixtures.of(c, ham));
    }
  }

  private static void theUnitStays(Connection c, long product, String statement, Object... args)
      throws SQLException {
    var before = TestSql.one(c, "SELECT unit, unit_id, price FROM product WHERE id = ?", product);
    var sellingUnits = SellingUnitFixtures.of(c, product);
    var refusal = assertThrows(SQLException.class, () -> TestSql.execute(c, statement, args));
    assertEquals("23505", refusal.getSQLState(), refusal.toString());
    assertEquals(
        before, TestSql.one(c, "SELECT unit, unit_id, price FROM product WHERE id = ?", product));
    assertEquals(sellingUnits, SellingUnitFixtures.of(c, product));
  }

  @Test
  void aBaseUnitWithABiggerUnitIsNotChangedAndTheRefusalReadsAsAConflict() throws SQLException {
    String toPc = "UPDATE product SET unit = 'pc', price = 5 WHERE id = ?";
    try (Connection c = source.getConnection()) {
      long tenant = business(c);
      long ham = ReportFixtures.product(c, tenant, "Hamonado", "pack", "120");
      long big =
          SellingUnitFixtures.bigger(c, ham, UnitFixtures.seeded(c, tenant, "pc"), 24, "2400");
      // Also to the very unit the bigger one uses, which the unique index alone would refuse.
      theUnitStays(c, ham, toPc, ham);
      SellingUnitFixtures.retire(c, big);
      theUnitStays(c, ham, toPc, ham);
      theUnitStays(c, ham, "UPDATE product SET unit = 'kg' WHERE id = ?", ham);
    }
  }

  @Test
  void aTierPriceOfAProductIsItsBaseUnitsTierPrice() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = business(c);
      long ham = ReportFixtures.product(c, tenant, "Hamonado", "pack", "120");
      long base = SellingUnitFixtures.base(c, ham);
      SellingUnitFixtures.bigger(c, ham, UnitFixtures.unit(c, tenant, "Case", false), 24, "2400");
      long gold = SellingUnitFixtures.tier(c, tenant, "Gold");
      TestSql.execute(
          c,
          "INSERT INTO product_tier_price(tenant_id,product_id,price_tier_id,price) VALUES"
              + " (?,?,?,99)",
          tenant,
          ham,
          gold);
      assertEquals(List.of(base + " " + gold + " 99.00"), SellingUnitFixtures.tierPrices(c, ham));
      TestSql.execute(c, "UPDATE product_tier_price SET price = 98 WHERE product_id = ?", ham);
      assertEquals(List.of(base + " " + gold + " 98.00"), SellingUnitFixtures.tierPrices(c, ham));
      TestSql.execute(c, "DELETE FROM product_tier_price WHERE product_id = ?", ham);
      assertEquals(List.of(), SellingUnitFixtures.tierPrices(c, ham));
    }
  }

  private static final LocalDate DAY = LocalDate.of(2026, 12, 28);

  private static long order(Connection c, long tenant, long reseller, int number, Line... lines)
      throws SQLException {
    return ReportFixtures.order(
        c, tenant, reseller, number, "delivered", DAY, Instant.parse("2026-12-24T01:00:00Z"), false, "", lines);
  }

  /** A quote of one line, by that release's own statement. */
  private static void quote(Connection c, long tenant, long reseller, long product)
      throws SQLException {
    long quote =
        TestSql.id(
            TestSql.one(
                c,
                "INSERT INTO quote(tenant_id,reseller_id,number,created_at,expires_on,delivery_date,"
                    + "total) VALUES (?,?,1,now(),current_date,current_date,240) RETURNING id",
                tenant,
                reseller));
    TestSql.execute(
        c,
        "INSERT INTO quote_line(tenant_id,quote_id,product_id,product_name,unit,quantity,price,"
            + "total) VALUES (?,?,?,'Hamonado','pack',2,120,240)",
        tenant,
        quote,
        product);
  }

  /** A report on the order with one line of the product, by that release's own statement. */
  private static void report(Connection c, long tenant, long order, long product)
      throws SQLException {
    long report =
        TestSql.id(
            TestSql.one(
                c,
                "INSERT INTO discrepancy_report(tenant_id,order_id,filed_by,filed_at,"
                    + "shortfall_total,idempotency_key) VALUES (?,?,'owner',now(),0,?) RETURNING id",
                tenant,
                order,
                UUID.randomUUID()));
    TestSql.execute(
        c,
        "INSERT INTO discrepancy_line(tenant_id,report_id,product_id,product_name,unit,"
            + "ordered_quantity,received_quantity,price,shortfall_total) VALUES"
            + " (?,?,?,'Hamonado','pc',2,2,120,0)",
        tenant,
        report,
        product);
  }

  /** What the newest line of a table captured. */
  private static String last(Connection c, String table, long tenant) throws SQLException {
    return SellingUnitFixtures.captured(
        TestSql.one(
            c,
            "SELECT selling_unit_id, unit_name, contains FROM "
                + table
                + " WHERE tenant_id = ? ORDER BY id DESC LIMIT 1",
            tenant));
  }

  @Test
  void aLineThatNamesOnlyAProductIsALineOfItsBaseUnit() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = business(c);
      long rosa = ReportFixtures.reseller(c, tenant, "Rosa", "+639171234567");
      long ham = ReportFixtures.product(c, tenant, "Hamonado", "pack", "120");
      String base = SellingUnitFixtures.base(c, ham) + " Packet 1";
      UnitFixtures.rename(c, UnitFixtures.seeded(c, tenant, "pack"), "Packet");
      SellingUnitFixtures.bigger(c, ham, UnitFixtures.unit(c, tenant, "Case", false), 24, "2400");
      long order = order(c, tenant, rosa, 1, new Line(ham, "Hamonado", "pack", "2", "120"));
      quote(c, tenant, rosa, ham);
      report(c, tenant, order, ham);
      for (String table : List.of("order_line", "quote_line", "discrepancy_line"))
        assertEquals(base, last(c, table, tenant), table);
      for (String table : List.of("order_line", "quote_line"))
        assertEquals(
            "Packet",
            TestSql.one(c, "SELECT base_unit_name FROM " + table + " WHERE tenant_id = ?", tenant)
                .get("base_unit_name"),
            table);
    }
  }

  /** A line this release wrote: a bigger unit with its name and what it contains. */
  private static void biggerLine(
      Connection c, long tenant, long order, long product, long sellingUnit) throws SQLException {
    TestSql.execute(
        c,
        "INSERT INTO order_line(tenant_id,order_id,product_id,product_name,unit,selling_unit_id,"
            + "unit_name,fractional,contains,base_unit_name,quantity,price,total) VALUES"
            + " (?,?,?,'Hamonado','pc',?,'Case',false,24,'pack',2,2400,4800)",
        tenant,
        order,
        product,
        sellingUnit);
  }

  @Test
  void aReportLineIsOfTheOrdersLastLineOfThatProductWithItsConversion() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = business(c);
      long rosa = ReportFixtures.reseller(c, tenant, "Rosa", "+639171234567");
      long ham = ReportFixtures.product(c, tenant, "Hamonado", "pack", "120");
      long base = SellingUnitFixtures.base(c, ham);
      long crate = UnitFixtures.unit(c, tenant, "Case", false);
      long big = SellingUnitFixtures.bigger(c, ham, crate, 24, "2400");

      long caseOnly = order(c, tenant, rosa, 1);
      biggerLine(c, tenant, caseOnly, ham, big);
      UnitFixtures.rename(c, crate, "Carton");
      report(c, tenant, caseOnly, ham);
      assertEquals(big + " Case 24", last(c, "discrepancy_line", tenant));

      // That release finds an order's lines by product, and so the last one of each.
      long both = order(c, tenant, rosa, 2);
      biggerLine(c, tenant, both, ham, big);
      TestSql.execute(
          c,
          "INSERT INTO order_line(tenant_id,order_id,product_id,product_name,unit,quantity,price,"
              + "total) VALUES (?,?,?,'Hamonado','pack',5,120,600)",
          tenant,
          both,
          ham);
      report(c, tenant, both, ham);
      assertEquals(base + " pack 1", last(c, "discrepancy_line", tenant));
    }
  }

  // M7

  private static long created(String path, String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .post(path)
        .then()
        .statusCode(201)
        .extract()
        .jsonPath()
        .getLong("id");
  }

  private static void put(String path, String body) {
    given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .put(path)
        .then()
        .statusCode(200);
  }

  private static String product(String price) {
    return "{\"name\":\"Hamonado\",\"unit\":\"pack\",\"price\":" + price + "}";
  }

  private static BigDecimal legacyPrice(Connection c, long product) throws SQLException {
    return (BigDecimal)
        TestSql.one(c, "SELECT price FROM product WHERE id = ?", product).get("price");
  }

  @Test
  @TestSecurity(
      user = "selling-both-homes",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-both-homes")})
  void whatThisReleaseSavesIsOneRowInEachHomeWithEqualValues() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestOwners.createBusiness(c, "selling-both-homes");
      long ham = created("/api/products", product("120"));
      assertEquals(List.of("pack 1 120.00 true"), SellingUnitFixtures.of(c, ham));
      put("/api/products/" + ham, product("130"));
      assertEquals(List.of("pack 1 130.00 true"), SellingUnitFixtures.of(c, ham));
      assertEquals(new BigDecimal("130.00"), legacyPrice(c, ham));

      long gold = created("/api/price-tiers", "{\"name\":\"Gold\"}");
      String path = "/api/products/" + ham + "/tier-prices/" + gold;
      String base = SellingUnitFixtures.base(c, ham) + " " + gold;
      for (String price : new String[] {"99.00", "98.00"}) {
        put(path, "{\"price\":" + price + "}");
        assertEquals(List.of(base + " " + price), SellingUnitFixtures.tierPrices(c, ham));
        assertEquals(List.of(gold + " " + price), SellingUnitFixtures.legacyTierPrices(c, ham));
      }
      given().basePath("").delete(path).then().statusCode(204);
      assertEquals(List.of(), SellingUnitFixtures.tierPrices(c, ham));
      assertEquals(List.of(), SellingUnitFixtures.legacyTierPrices(c, ham));
    }
  }

  @Test
  @TestSecurity(
      user = "selling-own-base",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-own-base")})
  void aNewProductHasItsBaseUnitWithNoHelpFromTheOldReleasesTrigger() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestOwners.createBusiness(c, "selling-own-base");
      TestSql.execute(c, "ALTER TABLE product DISABLE TRIGGER product_has_base");
      long ham;
      try {
        ham = created("/api/products", product("120"));
      } finally {
        TestSql.execute(c, "ALTER TABLE product ENABLE TRIGGER product_has_base");
      }
      assertEquals(List.of("pack 1 120.00 true"), SellingUnitFixtures.of(c, ham));
    }
  }
}
