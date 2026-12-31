package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Branches as stored, in plain SQL. A second one has a level at nothing for every variant. */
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

  /** Open branches of these names, each like {@link #cebu}; their ids. */
  static List<Long> open(Connection c, long tenant, List<String> names) throws SQLException {
    List<Long> ids = new ArrayList<>();
    for (String name : names)
      ids.add(
          TestSql.id(
              TestSql.one(
                  c,
                  "INSERT INTO branch(tenant_id,name,cutoff,delivery_days,created_at) VALUES"
                      + " (?,?,'14:00','{6,7}',now()) RETURNING id",
                  tenant,
                  name)));
    return ids;
  }

  /** A transfer the owner made between two branches, with this key and note and no movements. */
  static void transfer(Connection c, long from, long to, UUID key, String note)
      throws SQLException {
    TestSql.execute(
        c,
        "INSERT INTO stock_transfer(tenant_id,from_branch_id,to_branch_id,note,actor_user_id,at,"
            + "idempotency_key) SELECT b.id, f.id, ?, ?, b.owner_user_id, now(), ? FROM branch f"
            + " JOIN business b ON b.id = f.tenant_id WHERE f.id = ?",
        to,
        note,
        key,
        from);
  }

  /** The branches of a business as text the database writes, to compare before and after. */
  static List<String> all(Connection c, long tenant) throws SQLException {
    return TestSql.rows(
            c, "SELECT b::text AS r FROM branch b WHERE tenant_id = ? ORDER BY id", tenant)
        .stream()
        .map(row -> (String) row.get("r"))
        .toList();
  }

  /** Closes a branch, whatever is at it. */
  static void close(Connection c, long branch) throws SQLException {
    TestSql.execute(c, "UPDATE branch SET active = false WHERE id = ?", branch);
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
    at(c, "reseller", reseller, branch);
  }

  /** Puts a row of a table at a branch. */
  static void at(Connection c, String table, long id, long branch) throws SQLException {
    TestSql.execute(c, "UPDATE " + table + " SET branch_id = ? WHERE id = ?", branch, id);
  }

  /**
   * Tracks a variant's product, with this much of the variant at a branch and what it had at the
   * others.
   */
  static void stock(Connection c, long branch, long variant, String onHand) throws SQLException {
    TestSql.execute(
        c,
        "UPDATE product SET stock_tracked = true WHERE id = (SELECT product_id FROM"
            + " product_variant WHERE id = ?)",
        variant);
    TestSql.execute(
        c,
        "UPDATE stock_level SET on_hand = ?::numeric WHERE branch_id = ? AND variant_id = ?",
        onHand,
        branch,
        variant);
  }

  /** The level of a variant at a branch. */
  static long level(Connection c, long branch, long variant) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "SELECT id FROM stock_level WHERE branch_id = ? AND variant_id = ?",
            branch,
            variant));
  }

  /** What is on hand of a variant at a branch, as {@code "4.5"}. */
  static String onHand(Connection c, long branch, long variant) throws SQLException {
    return (String)
        TestSql.one(
                c,
                "SELECT trim_scale(on_hand)::text AS h FROM stock_level WHERE branch_id = ? AND"
                    + " variant_id = ?",
                branch,
                variant)
            .get("h");
  }

  /** The branch a row of a table is at. */
  static long branchOf(Connection c, String table, long id) throws SQLException {
    return TestSql.id(
        TestSql.one(c, "SELECT branch_id AS id FROM " + table + " WHERE id = ?", id));
  }
}
