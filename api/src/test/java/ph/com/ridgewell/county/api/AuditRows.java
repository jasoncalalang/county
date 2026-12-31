package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

/** The audit log as stored, read with plain SQL, for the tests of what each change records. */
final class AuditRows {
  private AuditRows() {}

  /** A business's entries, oldest first, with every column. */
  static List<Map<String, Object>> entries(Connection c, long tenant) throws SQLException {
    return TestSql.rows(
        c,
        "SELECT id, at, actor_user_id, action, product_id, price_tier_id, reseller_id, quote_id,"
            + " staff_user_id, invitation_id, unit_id, selling_unit_id, variant_id,"
            + " supplier_id, purchase_order_id, branch_id FROM audit_entry WHERE tenant_id = ? ORDER BY id",
        tenant);
  }

  /** The business's one entry, failing when there is not exactly one. */
  static Map<String, Object> only(Connection c, long tenant) throws SQLException {
    var entries = entries(c, tenant);
    if (entries.size() != 1)
      throw new AssertionError("Expected one audit entry, found " + entries.size() + ": " + entries);
    return entries.getFirst();
  }

  /** The business's newest entry, failing when it has none. */
  static Map<String, Object> last(Connection c, long tenant) throws SQLException {
    var entries = entries(c, tenant);
    if (entries.isEmpty()) throw new AssertionError("Expected an audit entry, found none");
    return entries.getLast();
  }

  /** The actions of a business's entries, oldest first. */
  static List<String> actions(Connection c, long tenant) throws SQLException {
    return entries(c, tenant).stream().map(e -> (String) e.get("action")).toList();
  }

  /** An entry's changes as {@code "field from -> to"}, with null for nothing, in the order written. */
  static List<String> changes(Connection c, long entry) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT field, from_value, to_value FROM audit_change WHERE entry_id = ? ORDER BY id",
            entry)
        .stream()
        .map(r -> r.get("field") + " " + r.get("from_value") + " -> " + r.get("to_value"))
        .toList();
  }

  /** The user id of the business's owner. */
  static long owner(Connection c, long tenant) throws SQLException {
    return TestSql.id(TestSql.one(c, "SELECT owner_user_id AS id FROM business WHERE id = ?", tenant));
  }

  /** A timestamptz as JDBC returns it, as an instant. */
  static java.time.Instant instant(Object value) {
    return value instanceof java.sql.Timestamp t
        ? t.toInstant()
        : ((java.time.OffsetDateTime) value).toInstant();
  }

  static long id(Map<String, Object> entry, String column) {
    return ((Number) entry.get(column)).longValue();
  }
}
