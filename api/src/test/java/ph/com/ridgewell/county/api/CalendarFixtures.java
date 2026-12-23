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
    TestSql.execute(
        c,
        "INSERT INTO delivery_blackout(tenant_id,blackout_date,label) VALUES (?,?::date,?)",
        tenant,
        date,
        label);
  }
}
