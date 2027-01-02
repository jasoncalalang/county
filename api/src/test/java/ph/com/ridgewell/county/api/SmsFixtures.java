package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import ph.com.ridgewell.county.domain.SmsRules;

/** The Semaphore connections and the texts of a business as stored (plan PI19, C). */
final class SmsFixtures {
  private SmsFixtures() {}

  /** A connection by these columns in turn: the business, its ref, the sealed key and its end. */
  static final String CONNECTION =
      "INSERT INTO sms_connection(tenant_id,ref,key_sealed,sender_name,connected_at,ended_at)"
          + " VALUES (?,?,?,'ROSA',now(),?::timestamptz)";

  /** A text by these columns in turn: the business, reseller, order, kind, state and reason. */
  static final String MESSAGE =
      "INSERT INTO sms_message(tenant_id,reseller_id,order_id,kind,state,reason,at,not_before)"
          + " VALUES (?,?,?,?,?,?,now(),now())";

  /**
   * Sees to whatever other tests left: a round is of every business of the schema, so a test that
   * runs one begins with nothing to do but its own.
   */
  static void nothingLeft(DataSource source) throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c,
          "UPDATE sms_message SET state = 'skipped', reason = 'expired' WHERE state = 'pending'");
    }
  }

  /** The connections of a business, oldest first, with every column. */
  static List<Map<String, Object>> connections(Connection c, long tenant) throws SQLException {
    return TestSql.rows(c, "SELECT * FROM sms_connection WHERE tenant_id = ? ORDER BY id", tenant);
  }

  /** The texts of a business, oldest first, with every column. */
  static List<Map<String, Object>> messages(Connection c, long tenant) throws SQLException {
    return TestSql.rows(c, "SELECT * FROM sms_message WHERE tenant_id = ? ORDER BY id", tenant);
  }

  /** The business has a Semaphore account that is not ended, and this reseller is texted. */
  static void texted(Connection c, long tenant, long reseller) throws SQLException {
    TestSql.execute(
        c,
        CONNECTION,
        tenant,
        java.util.UUID.randomUUID().toString().substring(0, 22),
        "v1.none.none",
        null);
    TestSql.execute(c, "UPDATE reseller SET sms = true WHERE id = ?", reseller);
  }

  /** A text of this kind waits of the order of this reseller that is not delivered yet; its id. */
  static long waiting(Connection c, PaymentShop s, PaymentShop.Buyer buyer, String kind, Instant at)
      throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO sms_message(tenant_id,reseller_id,order_id,kind,state,at,not_before)"
                + " VALUES (?,?,?,?,'pending',?,?) RETURNING id",
            s.tenant(),
            buyer.id(),
            buyer.placed(),
            kind,
            Timestamp.from(at),
            Timestamp.from(SmsRules.dueAt(at))));
  }
}
