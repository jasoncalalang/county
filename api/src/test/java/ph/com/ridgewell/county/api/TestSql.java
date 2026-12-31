package ph.com.ridgewell.county.api;

import java.sql.*;
import java.util.*;

/** Plain JDBC for test fixtures and migration checks. The application uses Panache. */
public final class TestSql {
  private TestSql() {}

  public static List<Map<String, Object>> rows(Connection c, String sql, Object... args)
      throws SQLException {
    try (PreparedStatement s = c.prepareStatement(sql)) {
      for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i]);
      try (ResultSet r = s.executeQuery()) {
        List<Map<String, Object>> rows = new ArrayList<>();
        var meta = r.getMetaData();
        while (r.next()) {
          Map<String, Object> row = new LinkedHashMap<>();
          for (int i = 1; i <= meta.getColumnCount(); i++)
            row.put(meta.getColumnLabel(i), r.getObject(i));
          rows.add(row);
        }
        return rows;
      }
    }
  }

  public static Map<String, Object> one(Connection c, String sql, Object... args)
      throws SQLException {
    var rows = rows(c, sql, args);
    if (rows.size() != 1) throw new AssertionError("Expected one row, got " + rows.size());
    return rows.getFirst();
  }

  public static int execute(Connection c, String sql, Object... args) throws SQLException {
    try (PreparedStatement s = c.prepareStatement(sql)) {
      for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i]);
      return s.executeUpdate();
    }
  }

  /** Fails the test, as an assertion, when the migrated schema has no such table. */
  public static void requireTable(Connection c, String table) throws SQLException {
    org.junit.jupiter.api.Assertions.assertNotNull(
        one(c, "SELECT to_regclass(current_schema() || '.' || ?)::text AS t", table).get("t"),
        "the " + table + " table does not exist");
  }

  /**
   * The branch a business has from the start, as SQL for the row of an insert: of the id of a
   * business, or of what the statement calls it, such as {@code "business.id"}.
   */
  public static String firstBranch(Object tenant) {
    return "(SELECT min(id) FROM branch WHERE tenant_id = " + tenant + ")";
  }

  /** What names the branch of a row in an insert: a column and its value, each with its comma. */
  record AtBranch(String column, String value) {}

  /**
   * The same for a fixture that migration tests use too: nothing in the schema of a release before
   * branches.
   */
  static AtBranch atBranch(Connection c, String branch) throws SQLException {
    var table = one(c, "SELECT to_regclass(current_schema() || '.branch')::text AS t").get("t");
    return table == null ? new AtBranch("", "") : new AtBranch("branch_id,", branch + ",");
  }

  public static long id(Map<String, Object> row) {
    return ((Number) row.get("id")).longValue();
  }
}
