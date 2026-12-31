package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/** Branches as stored, in plain SQL: a second one comes with no level, as no release adds one yet. */
final class BranchFixtures {
  private BranchFixtures() {}

  /** The branch every business has from the start. */
  static long first(Connection c, long tenant) throws SQLException {
    return TestSql.id(TestSql.one(c, "SELECT min(id) AS id FROM branch WHERE tenant_id = ?", tenant));
  }

  /** A second branch, Cebu, that delivers on weekends with a cut-off of 14:00; its id. */
  static long cebu(Connection c, long tenant) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO branch(tenant_id,name,cutoff,delivery_days,created_at) VALUES"
                + " (?,'Cebu','14:00','{6,7}',now()) RETURNING id",
            tenant));
  }

  /** Makes a date a day without delivery at a branch. */
  static void closeDay(Connection c, long branch, String date) throws SQLException {
    TestSql.execute(
        c,
        "INSERT INTO delivery_blackout(tenant_id,branch_id,blackout_date) SELECT tenant_id, id,"
            + " ?::date FROM branch WHERE id = ?",
        date,
        branch);
  }

  /** Gives a weekday its own cut-off at a branch. */
  static void cutoff(Connection c, long branch, int day, String time) throws SQLException {
    TestSql.execute(
        c,
        "INSERT INTO cutoff_override(tenant_id,branch_id,day_of_week,cutoff) SELECT tenant_id, id,"
            + " ?, ?::time FROM branch WHERE id = ?",
        day,
        time,
        branch);
  }

  /** A branch's cut-offs by weekday and days without delivery, as {@code "5=12:00:00"}. */
  static List<String> rowsOf(Connection c, long branch) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT day_of_week || '=' || cutoff AS r FROM cutoff_override WHERE branch_id = ?"
                + " UNION ALL SELECT blackout_date::text FROM delivery_blackout WHERE branch_id = ?"
                + " ORDER BY 1",
            branch,
            branch)
        .stream()
        .map(row -> (String) row.get("r"))
        .toList();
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

  /** Puts a reseller at a branch. */
  static void move(Connection c, long reseller, long branch) throws SQLException {
    TestSql.execute(c, "UPDATE reseller SET branch_id = ? WHERE id = ?", branch, reseller);
  }

  /** The branch a row of a table is at. */
  static long branchOf(Connection c, String table, long id) throws SQLException {
    return TestSql.id(
        TestSql.one(c, "SELECT branch_id AS id FROM " + table + " WHERE id = ?", id));
  }
}
