package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;

/** Branches as stored, in plain SQL: a second one comes with no level, as no release adds one yet. */
final class BranchFixtures {
  private BranchFixtures() {}

  /** The branch every business has from the start. */
  static long first(Connection c, long tenant) throws SQLException {
    return TestSql.id(TestSql.one(c, "SELECT min(id) AS id FROM branch WHERE tenant_id = ?", tenant));
  }

  /** Gives a branch a cut-off and days, such as {@code {2,4}}, and leaves its business as it is. */
  static void calendar(Connection c, long branch, String cutoff, String days) throws SQLException {
    TestSql.execute(
        c,
        "UPDATE branch SET cutoff = ?::time, delivery_days = ?::int[] WHERE id = ?",
        cutoff,
        days,
        branch);
  }

  /** What a branch, or a business, delivers by: {@code "09:00:00 {2,4}"}. */
  static String calendarOf(Connection c, String table, long id) throws SQLException {
    return (String)
        TestSql.one(
                c,
                "SELECT cutoff || ' ' || delivery_days::text AS m FROM " + table + " WHERE id = ?",
                id)
            .get("m");
  }
}
