package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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

  /** What Google says the address of a user is, as county last saw it. */
  static void address(Connection c, long user, String address) throws SQLException {
    TestSql.execute(c, "UPDATE app_user SET email = ? WHERE id = ?", address, user);
  }

  /** The owner of a business has this address and wants email since this moment; their user id. */
  static long owner(Connection c, PaymentShop s, String address, Instant since)
      throws SQLException {
    long owner = s.owner(c);
    address(c, owner, address);
    NotificationFixtures.wantsEmail(c, s.tenant(), owner, since);
    return owner;
  }

  /** Somebody with this address joins a business a day before this moment; their user id. */
  static long staff(Connection c, PaymentShop s, String address, Instant now)
      throws SQLException {
    long user = TestOwners.addStaff(c, s.tenant(), "email-staff-" + UUID.randomUUID());
    address(c, user, address);
    joined(c, user, now.minus(Duration.ofDays(1)));
    return user;
  }

  /** A staff member joined at this moment. */
  static void joined(Connection c, long user, Instant at) throws SQLException {
    TestSql.execute(
        c, "UPDATE staff_member SET joined_at = ? WHERE user_id = ?", Timestamp.from(at), user);
  }

  /** The owner removes a staff member. */
  static void removed(Connection c, long user) throws SQLException {
    TestSql.execute(c, "DELETE FROM staff_member WHERE user_id = ?", user);
  }

  /** An order was placed at this moment, and an email of it waits for this member; the email's id. */
  static long pending(Connection c, PaymentShop s, long user, Instant at) throws SQLException {
    long event = NotificationFixtures.placements(c, s, 1, at).getFirst();
    TestSql.execute(c, "UPDATE notification SET dispatched_at = at WHERE id = ?", event);
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO email_delivery(tenant_id,notification_id,user_id,state,tries,not_before)"
                + " VALUES (?,?,?,'pending',0,?) RETURNING id",
            s.tenant(),
            event,
            user,
            Timestamp.from(at)));
  }

  /**
   * So many events of a reseller at this moment were seen to, and each made one email that was sent.
   * It is to nobody who is a member, so that whoever is one has only their own.
   */
  static void made(Connection c, PaymentShop.Buyer buyer, int emails, Instant at)
      throws SQLException {
    made(c, buyer, emails, at, "'sent', 0, at, at");
  }

  /** The same with what became of them: the state, the tries, when one began and when it was over. */
  static void made(
      Connection c, PaymentShop.Buyer buyer, int emails, Instant at, String became)
      throws SQLException {
    for (long event : NotificationFixtures.placements(c, buyer, emails, at)) {
      TestSql.execute(c, "UPDATE notification SET dispatched_at = at WHERE id = ?", event);
      TestSql.execute(
          c,
          "INSERT INTO email_delivery(tenant_id,notification_id,user_id,not_before,"
              + "state,tries,claimed_at,closed_at)"
              + " SELECT tenant_id, id, 0, at + interval '25 minutes', "
              + became
              + " FROM notification WHERE id = ?",
          event);
    }
  }

  /** One event of a reseller at this moment was seen to, and made so many emails that were sent. */
  static void madeOfOneEvent(Connection c, PaymentShop.Buyer buyer, int emails, Instant at)
      throws SQLException {
    long event = NotificationFixtures.placements(c, buyer, 1, at).getFirst();
    TestSql.execute(c, "UPDATE notification SET dispatched_at = at WHERE id = ?", event);
    TestSql.execute(
        c,
        "INSERT INTO email_delivery(tenant_id,notification_id,user_id,state,tries,not_before,"
            + "claimed_at,closed_at)"
            + " SELECT n.tenant_id, n.id, -member, 'sent', 0, n.at, n.at, n.at"
            + " FROM notification n, generate_series(1, ?) member WHERE n.id = ?",
        emails,
        event);
  }

  /** How many emails each of these events made, in their order. */
  static List<Long> emailsOf(Connection c, List<Long> events) throws SQLException {
    var emails = new ArrayList<Long>();
    for (long event : events)
      emails.add(
          (Long)
              TestSql.one(
                      c, "SELECT count(*) AS n FROM email_delivery WHERE notification_id = ?", event)
                  .get("n"));
    return emails;
  }

  /** The sending of an email began at this moment, and nobody wrote what became of it. */
  static void leftSending(Connection c, long email, Instant at) throws SQLException {
    TestSql.execute(
        c,
        "UPDATE email_delivery SET state = 'sending', claimed_at = ? WHERE id = ?",
        Timestamp.from(at),
        email);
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
