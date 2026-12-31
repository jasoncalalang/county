package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * The delivery calendar written with plain SQL (plan PI7), for the tests that date orders before
 * the owner's operations exist and for those that set a calendar up without going through them.
 */
final class CalendarFixtures {
  private CalendarFixtures() {}

  /** Makes {@code date} a day without delivery for the business. */
  static void closeDay(Connection c, long tenant, String date, String label) throws SQLException {
    var at = TestSql.atBranch(c, TestSql.firstBranch(tenant));
    TestSql.execute(
        c,
        "INSERT INTO delivery_blackout("
            + at.column()
            + "tenant_id,blackout_date,label) VALUES ("
            + at.value()
            + "?,?::date,?)",
        tenant,
        date,
        label);
  }

  /** Gives a weekday, 1 Monday to 7 Sunday, its own cut-off such as {@code 12:00}. */
  static void cutoff(Connection c, long tenant, int day, String time) throws SQLException {
    var at = TestSql.atBranch(c, TestSql.firstBranch(tenant));
    TestSql.execute(
        c,
        "INSERT INTO cutoff_override("
            + at.column()
            + "tenant_id,day_of_week,cutoff) VALUES ("
            + at.value()
            + "?,?,?::time)",
        tenant,
        day,
        time);
  }

  /** Sets a reseller's own delivery days, as an array literal such as {@code {3}}. */
  static void resellerDays(Connection c, long reseller, String days) throws SQLException {
    TestSql.execute(c, "UPDATE reseller SET delivery_days = ?::int[] WHERE id = ?", days, reseller);
  }
}
