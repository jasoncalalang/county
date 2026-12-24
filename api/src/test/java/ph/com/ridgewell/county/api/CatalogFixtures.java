package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.agroal.api.AgroalDataSource;
import io.quarkus.arc.Arc;
import java.sql.Connection;
import java.sql.SQLException;

/**
 * Businesses, products, tier prices and lines written as this release stores them: every row with
 * its parents and every column a line captures, and nothing left for a trigger to fill in. A
 * business with its units, and a product with its variant and base selling unit, are one statement
 * each.
 */
final class CatalogFixtures {
  private CatalogFixtures() {}

  /**
   * How a request's line names what is ordered of a product: {@code "sellingUnitId":7}, its base
   * selling unit. Read on a connection of its own, so the product must be committed.
   */
  static String baseOf(long product) {
    return "\"sellingUnitId\":" + baseId(product);
  }

  private static long baseId(long product) {
    try (Connection c = Arc.container().instance(AgroalDataSource.class).get().getConnection()) {
      return SellingUnitFixtures.base(c, product);
    } catch (SQLException e) {
      throw new AssertionError("no base selling unit of product " + product, e);
    }
  }

  /** The path of a product's base selling unit, where its price and tier prices are changed. */
  static String basePath(long product) {
    return "/api/products/" + product + "/selling-units/" + baseId(product);
  }

  /** Another price for a product, by its owner: on its base selling unit. */
  static void savePrice(long product, String price) {
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"price\":" + price + ",\"active\":true}")
        .put(basePath(product))
        .then()
        .statusCode(200);
  }

  /** How a request names a unit of the signed-in owner's business: {@code "unitId":7}. */
  static String inUnit(String name) {
    return "\"unitId\":" + unitId(name);
  }

  static long unitId(String name) {
    return given()
        .basePath("")
        .get("/api/units")
        .then()
        .statusCode(200)
        .extract()
        .jsonPath()
        .getLong("find { it.name == '" + name + "' }.id");
  }

  /** A business of this user, open every day until 16:00, with the three units each starts with. */
  static long business(Connection c, long owner) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "WITH b AS (INSERT INTO business(owner_user_id,name,cutoff,delivery_days) VALUES (?,"
                + " 'Fixture business', '16:00', ARRAY[1,2,3,4,5,6,7]) RETURNING id), u AS (INSERT"
                + " INTO unit(tenant_id,name,fractional,code) SELECT b.id, s.code, s.fractional,"
                + " s.code FROM b, (VALUES (1,'pack',false), (2,'kg',true), (3,'pc',false)) AS"
                + " s(place,code,fractional) ORDER BY s.place) SELECT id FROM b",
            owner));
  }

  /** An active product with no minimum, by the unit every business starts with that has this code. */
  static long product(Connection c, long tenant, String name, String code, String price)
      throws SQLException {
    return product(c, tenant, name, code, price, true, "0");
  }

  static long product(
      Connection c,
      long tenant,
      String name,
      String code,
      String price,
      boolean active,
      String minimum)
      throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "WITH p AS (INSERT INTO product(tenant_id,name,unit_id,active,min_order_quantity)"
                + " SELECT tenant_id, ?, id, ?, ?::numeric FROM unit WHERE tenant_id = ? AND code ="
                + " ? RETURNING id, tenant_id, unit_id), v AS (INSERT INTO"
                + " product_variant(tenant_id,product_id) SELECT tenant_id, id FROM p RETURNING"
                + " id), s AS (INSERT INTO selling_unit(tenant_id,variant_id,unit_id,contains,"
                + "price) SELECT p.tenant_id, v.id, p.unit_id, 1, ?::numeric FROM p, v) SELECT id"
                + " FROM p",
            name,
            active,
            minimum,
            tenant,
            code,
            price));
  }

  /** The id of the variant a product was made with. */
  static long firstVariant(Connection c, long product) throws SQLException {
    return TestSql.id(
        TestSql.one(c, "SELECT min(id) AS id FROM product_variant WHERE product_id = ?", product));
  }

  /** The same, read on a connection of its own, so the product must be committed. */
  static long firstVariant(long product) {
    try (Connection c = Arc.container().instance(AgroalDataSource.class).get().getConnection()) {
      return firstVariant(c, product);
    } catch (SQLException e) {
      throw new AssertionError("no variant of product " + product, e);
    }
  }

  /**
   * One more variant of a product, active, with its base selling unit in the product's unit at this
   * price; its id.
   */
  static long variant(Connection c, long product, String label, String price) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "WITH p AS (SELECT id, tenant_id, unit_id FROM product WHERE id = ?), v AS (INSERT INTO"
                + " product_variant(tenant_id,product_id,label) SELECT tenant_id, id, ? FROM p"
                + " RETURNING id), s AS (INSERT INTO"
                + " selling_unit(tenant_id,variant_id,unit_id,contains,price) SELECT p.tenant_id,"
                + " v.id, p.unit_id, 1, ?::numeric FROM p, v) SELECT id FROM v",
            product,
            label,
            price));
  }

  /** Another price for a product, on its base selling unit, with the product held as a save holds it. */
  static void reprice(Connection c, long product, String price) throws SQLException {
    TestSql.rows(c, "SELECT id FROM product WHERE id = ? FOR NO KEY UPDATE", product);
    TestSql.execute(
        c,
        "UPDATE selling_unit SET price = ?::numeric WHERE id = ?",
        price,
        SellingUnitFixtures.base(c, product));
  }

  /** The price of a product's base selling unit under a tier. */
  static void tierPrice(Connection c, long tenant, long product, long tier, String price)
      throws SQLException {
    SellingUnitFixtures.tierPrice(c, tenant, SellingUnitFixtures.base(c, product), tier, price);
  }

  /**
   * What a line captured of a product by its base selling unit: the product's name, and the name of
   * the unit, one of the business's, which need not be the product's of today.
   */
  record Item(long product, String name, String unit) {}

  static void orderLine(
      Connection c, long tenant, long order, Item item, String quantity, String price, String total)
      throws SQLException {
    placedLine(c, "order_line(order_id", tenant, order, item, quantity, price, total);
  }

  static void quoteLine(
      Connection c, long tenant, long quote, Item item, String quantity, String price, String total)
      throws SQLException {
    placedLine(c, "quote_line(quote_id", tenant, quote, item, quantity, price, total);
  }

  private static void placedLine(
      Connection c,
      String tableAndParent,
      long tenant,
      long parent,
      Item item,
      String quantity,
      String price,
      String total)
      throws SQLException {
    boolean fractional = fractional(c, tenant, item.unit());
    TestSql.execute(
        c,
        "INSERT INTO "
            + tableAndParent
            + ",tenant_id,product_id,product_name,selling_unit_id,unit_name,fractional,"
            + "base_unit_name,quantity,price,total) VALUES"
            + " (?,?,?,?,?,?,?,?,?::numeric,?::numeric,?::numeric)",
        parent,
        tenant,
        item.product(),
        item.name(),
        SellingUnitFixtures.base(c, item.product()),
        item.unit(),
        fractional,
        item.unit(),
        quantity,
        price,
        total);
  }

  static void discrepancyLine(
      Connection c,
      long tenant,
      long report,
      Item item,
      String ordered,
      String received,
      String price,
      String shortfall)
      throws SQLException {
    boolean fractional = fractional(c, tenant, item.unit());
    TestSql.execute(
        c,
        "INSERT INTO discrepancy_line(tenant_id,report_id,product_id,product_name,selling_unit_id,"
            + "unit_name,fractional,ordered_quantity,received_quantity,price,shortfall_total)"
            + " VALUES (?,?,?,?,?,?,?,?::numeric,?::numeric,?::numeric,?::numeric)",
        tenant,
        report,
        item.product(),
        item.name(),
        SellingUnitFixtures.base(c, item.product()),
        item.unit(),
        fractional,
        ordered,
        received,
        price,
        shortfall);
  }

  private static boolean fractional(Connection c, long tenant, String unit) throws SQLException {
    return (Boolean)
        TestSql.one(
                c, "SELECT fractional FROM unit WHERE tenant_id = ? AND name = ?", tenant, unit)
            .get("fractional");
  }
}
