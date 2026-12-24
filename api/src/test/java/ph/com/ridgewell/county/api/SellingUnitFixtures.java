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

  /** The id of a variant's selling unit that contains 1. */
  static long baseOf(Connection c, long variant) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c, "SELECT id FROM selling_unit WHERE variant_id = ? AND contains = 1", variant));
  }

  /** A bigger unit of a product's first variant, active; its id. */
  static long bigger(Connection c, long product, long unit, int contains, String price)
      throws SQLException {
    return sold(c, CatalogFixtures.firstVariant(c, product), unit, contains, price);
  }

  /** A bigger unit of a variant, active; its id. */
  static long sold(Connection c, long variant, long unit, int contains, String price)
      throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO selling_unit(tenant_id,variant_id,unit_id,contains,price) SELECT"
                + " tenant_id, id, ?, ?, ?::numeric FROM product_variant WHERE id = ? RETURNING id",
            unit,
            contains,
            price,
            variant));
  }

  static void retire(Connection c, long sellingUnit) throws SQLException {
    TestSql.execute(c, "UPDATE selling_unit SET active = false WHERE id = ?", sellingUnit);
  }

  /** A product's units as {@code "name contains price active"}, in the order they were made. */
  static List<String> of(Connection c, long product) throws SQLException {
    return units(c, "v.product_id", product);
  }

  /** The same of one of its variants. */
  static List<String> ofVariant(Connection c, long variant) throws SQLException {
    return units(c, "v.id", variant);
  }

  private static List<String> units(Connection c, String owner, long id) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT u.name || ' ' || s.contains || ' ' || s.price || ' ' || s.active AS s"
                + " FROM selling_unit s JOIN product_variant v ON v.tenant_id = s.tenant_id AND"
                + " v.id = s.variant_id JOIN unit u ON u.tenant_id = s.tenant_id AND"
                + " u.id = s.unit_id WHERE "
                + owner
                + " = ? ORDER BY s.id",
            id)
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
}
