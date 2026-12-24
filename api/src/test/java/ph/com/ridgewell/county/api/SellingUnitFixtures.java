package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

/** The units a product is sold by, as stored, in plain SQL. */
final class SellingUnitFixtures {
  private SellingUnitFixtures() {}

  /** The id of the unit a product is counted in: its first variant's one that contains 1. */
  static long base(Connection c, long product) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "SELECT s.id FROM selling_unit s JOIN product_variant v ON v.id = s.variant_id"
                + " WHERE v.product_id = ? AND s.contains = 1 ORDER BY v.id LIMIT 1",
            product));
  }

  /** A bigger unit of a product, active; its id. */
  static long bigger(Connection c, long product, long unit, int contains, String price)
      throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO selling_unit(tenant_id,variant_id,unit_id,contains,price) SELECT"
                + " tenant_id, id, ?, ?, ?::numeric FROM product_variant WHERE product_id = ?"
                + " ORDER BY id LIMIT 1 RETURNING id",
            unit,
            contains,
            price,
            product));
  }

  static void retire(Connection c, long sellingUnit) throws SQLException {
    TestSql.execute(c, "UPDATE selling_unit SET active = false WHERE id = ?", sellingUnit);
  }

  /** A product's units as {@code "name contains price active"}, in the order they were made. */
  static List<String> of(Connection c, long product) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT u.name || ' ' || s.contains || ' ' || s.price || ' ' || s.active AS s"
                + " FROM selling_unit s JOIN product_variant v ON v.tenant_id = s.tenant_id AND"
                + " v.id = s.variant_id JOIN unit u ON u.tenant_id = s.tenant_id AND"
                + " u.id = s.unit_id WHERE v.product_id = ? ORDER BY s.id",
            product)
        .stream()
        .map(row -> (String) row.get("s"))
        .toList();
  }

  /** The tier prices of a product, by selling unit, as {@code "selling-unit tier price"}. */
  static List<String> tierPrices(Connection c, long product) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT t.selling_unit_id || ' ' || t.price_tier_id || ' ' || t.price AS p FROM"
                + " selling_unit_tier_price t JOIN selling_unit s ON s.id = t.selling_unit_id JOIN"
                + " product_variant v ON v.id = s.variant_id WHERE v.product_id = ? ORDER BY t.id",
            product)
        .stream()
        .map(row -> (String) row.get("p"))
        .toList();
  }

  /** The tier prices the release before selling units reads, as {@code "tier price"}. */
  static List<String> legacyTierPrices(Connection c, long product) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT price_tier_id || ' ' || price AS p FROM product_tier_price WHERE product_id = ?"
                + " ORDER BY id",
            product)
        .stream()
        .map(row -> (String) row.get("p"))
        .toList();
  }

  static long tier(Connection c, long tenant, String name) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c, "INSERT INTO price_tier(tenant_id,name) VALUES (?,?) RETURNING id", tenant, name));
  }

  /** The price of a product's selling unit under a tier. */
  static void tierPrice(Connection c, long tenant, long sellingUnit, long tier, String price)
      throws SQLException {
    TestSql.execute(
        c,
        "INSERT INTO selling_unit_tier_price(tenant_id,selling_unit_id,price_tier_id,price)"
            + " VALUES (?,?,?,?::numeric)",
        tenant,
        sellingUnit,
        tier,
        price);
  }

  /** What a line captured of its unit: the selling unit, its name and what it contains. */
  static String captured(Map<String, Object> line) {
    return line.get("selling_unit_id") + " " + line.get("unit_name") + " " + line.get("contains");
  }

  private static final List<String> LINE_TABLES =
      List.of("order_line", "quote_line", "discrepancy_line");

  /** Turns the triggers that complete the lines of the release before selling units off or on. */
  static void lineTriggers(Connection c, String state) throws SQLException {
    for (String table : LINE_TABLES)
      TestSql.execute(c, "ALTER TABLE " + table + " " + state + " TRIGGER line_fill_item");
  }
}
