package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

/** A business's units as stored, and products put on them, in plain SQL. */
final class UnitFixtures {
  private UnitFixtures() {}

  /** A unit the business made itself; its id. */
  static long unit(Connection c, long tenant, String name, boolean fractional) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO unit(tenant_id,name,fractional) VALUES (?,?,?) RETURNING id",
            tenant,
            name,
            fractional));
  }

  /** The id of the unit every business starts with that has this code. */
  static long seeded(Connection c, long tenant, String code) throws SQLException {
    return TestSql.id(
        TestSql.one(c, "SELECT id FROM unit WHERE tenant_id = ? AND code = ?", tenant, code));
  }

  static void rename(Connection c, long unit, String name) throws SQLException {
    TestSql.execute(c, "UPDATE unit SET name = ? WHERE id = ?", name, unit);
  }

  /**
   * Puts a product on a unit as the API does: every base selling unit, then the product's unit and
   * the code the old release reads.
   */
  static void put(Connection c, long product, long unit) throws SQLException {
    TestSql.execute(
        c,
        "UPDATE selling_unit s SET unit_id = ? FROM product_variant v WHERE v.id = s.variant_id"
            + " AND v.product_id = ? AND s.contains = 1",
        unit,
        product);
    TestSql.execute(
        c,
        "UPDATE product SET unit_id = u.id, unit = coalesce(u.code, CASE WHEN u.fractional THEN"
            + " 'kg' ELSE 'pc' END) FROM unit u WHERE product.id = ? AND u.id = ?",
        product,
        unit);
  }

  /** A business's units as {@code "name fractional active code"}, in the order they were made. */
  static List<String> units(Connection c, long tenant) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT name || ' ' || fractional || ' ' || active || ' ' || coalesce(code, '-') AS u"
                + " FROM unit WHERE tenant_id = ? ORDER BY id",
            tenant)
        .stream()
        .map(row -> (String) row.get("u"))
        .toList();
  }

  /** What a new business has. */
  static final List<String> SEEDED =
      List.of("pack false true pack", "kg true true kg", "pc false true pc");

  /** The captured unit name of a row and whether it takes fractions. */
  static String captured(Map<String, Object> line) {
    return line.get("unit_name") + " " + line.get("fractional");
  }
}
