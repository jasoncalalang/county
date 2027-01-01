package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;

/** What became of the emails of a business, as stored (plan PI19, PR B). */
final class EmailFixtures {
  private EmailFixtures() {}

  /**
   * Sees to whatever other tests left: a round is of every business of the schema, oldest first, so a
   * test that runs one begins with nothing to do but its own.
   */
  static void nothingLeft(DataSource source) throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c, "UPDATE notification SET dispatched_at = now() WHERE dispatched_at IS NULL");
      TestSql.execute(
          c,
          "UPDATE email_delivery SET state = 'skipped', closed_at = now() WHERE closed_at IS NULL");
    }
  }

  /** How many of the notifications of a business wait to be seen to. */
  static long waiting(Connection c, long tenant) throws SQLException {
    return (Long)
        TestSql.one(
                c,
                "SELECT count(*) AS n FROM notification WHERE tenant_id = ?"
                    + " AND dispatched_at IS NULL",
                tenant)
            .get("n");
  }

  /** The emails of a business, in the order they were made, with every column. */
  static List<Map<String, Object>> deliveries(Connection c, long tenant) throws SQLException {
    return TestSql.rows(c, "SELECT * FROM email_delivery WHERE tenant_id = ? ORDER BY id", tenant);
  }
}
