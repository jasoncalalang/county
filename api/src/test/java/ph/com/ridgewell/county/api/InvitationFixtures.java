package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;

/** Staff invitations written straight into the table, for the tests of the invited person's side. */
final class InvitationFixtures {
  private InvitationFixtures() {}

  /** An invitation invited by the business's owner; the times are ISO-8601 instants. */
  static long invite(Connection c, long tenant, String email, String invitedAt, String expiresAt)
      throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO staff_invitation(tenant_id, email, invited_by_user_id, invited_at,"
                + " expires_at) SELECT id, ?, owner_user_id, ?::timestamptz, ?::timestamptz"
                + " FROM business WHERE id = ? RETURNING id",
            email,
            invitedAt,
            expiresAt,
            tenant));
  }

  /** An invitation sent now that lasts a week. */
  static long inviteForAWeek(Connection c, long tenant, String email) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO staff_invitation(tenant_id, email, invited_by_user_id, invited_at,"
                + " expires_at) SELECT id, ?, owner_user_id, now(), now() + interval '7 days'"
                + " FROM business WHERE id = ? RETURNING id",
            email,
            tenant));
  }

  /** An invitation that expired a day ago. */
  static long inviteExpired(Connection c, long tenant, String email) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO staff_invitation(tenant_id, email, invited_by_user_id, invited_at,"
                + " expires_at) SELECT id, ?, owner_user_id, now() - interval '8 days',"
                + " now() - interval '1 day' FROM business WHERE id = ? RETURNING id",
            email,
            tenant));
  }

  static void nameBusiness(Connection c, long tenant, String name) throws SQLException {
    TestSql.execute(c, "UPDATE business SET name = ? WHERE id = ?", name, tenant);
  }

  static long invitations(Connection c, long tenant) throws SQLException {
    return ((Number)
            TestSql.one(c, "SELECT count(*) AS n FROM staff_invitation WHERE tenant_id = ?", tenant)
                .get("n"))
        .longValue();
  }
}
