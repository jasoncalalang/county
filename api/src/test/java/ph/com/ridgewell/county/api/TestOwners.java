package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;

public final class TestOwners {
  private TestOwners() {}

  /** A user known by this Google subject, with no business and no staff row. */
  private static long createUser(Connection c, String subject) throws SQLException {
    long user;
    try (var s = c.prepareStatement("INSERT INTO app_user DEFAULT VALUES RETURNING id");
        var r = s.executeQuery()) {
      r.next();
      user = r.getLong(1);
    }
    try (var s =
        c.prepareStatement(
            "INSERT INTO external_identity(provider,subject,user_id) VALUES ('google',?,?)")) {
      s.setString(1, subject);
      s.setLong(2, user);
      s.executeUpdate();
    }
    return user;
  }

  public static long createBusiness(Connection c, String subject) throws SQLException {
    long user = createUser(c, subject);
    try (var s =
        c.prepareStatement(
            "INSERT INTO business(owner_user_id,name,cutoff,delivery_days) VALUES (?, 'Fixture"
                + " business', '16:00', ARRAY[1,2,3,4,5,6,7]) RETURNING id")) {
      s.setLong(1, user);
      try (var r = s.executeQuery()) {
        r.next();
        return r.getLong(1);
      }
    }
  }

  /**
   * Makes the Google subject a staff member of the business, invited by its owner. Returns the new
   * user's id.
   */
  public static long addStaff(Connection c, long tenant, String subject) throws SQLException {
    long user = createUser(c, subject);
    addStaffRow(c, tenant, user);
    return user;
  }

  /** Makes an existing user a staff member of the business, invited by its owner. */
  public static void addStaffRow(Connection c, long tenant, long user) throws SQLException {
    try (var s =
        c.prepareStatement(
            "INSERT INTO staff_member(tenant_id,user_id,invited_by_user_id) SELECT id, ?,"
                + " owner_user_id FROM business WHERE id = ?")) {
      s.setLong(1, user);
      s.setLong(2, tenant);
      s.executeUpdate();
    }
  }
}
