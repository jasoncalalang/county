package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** Which tables tell of a write (plan PI20, T6). */
@QuarkusTest
class LiveSchemaTest {
  @Inject AgroalDataSource source;

  /** The tables of a business, each with the writes it tells of; empty for none. */
  private static Map<String, String> tables(Connection c) throws SQLException {
    Map<String, String> tables = new TreeMap<>();
    for (var row :
        TestSql.rows(
            c,
            "SELECT t.tablename AS name, coalesce(string_agg(g.event_manipulation, ' ' ORDER BY"
                + " g.event_manipulation COLLATE \"C\"), '') AS writes FROM pg_tables t LEFT JOIN"
                + " information_schema.triggers g ON g.event_object_schema = t.schemaname AND"
                + " g.event_object_table = t.tablename AND g.trigger_name = 'county_changed' AND"
                + " g.action_timing = 'AFTER' WHERE t.schemaname = current_schema() AND"
                + " (t.tablename = 'business' OR EXISTS (SELECT 1 FROM information_schema.columns k"
                + " WHERE k.table_schema = t.schemaname AND k.table_name = t.tablename AND"
                + " k.column_name = 'tenant_id')) GROUP BY t.tablename"))
      tables.put((String) row.get("name"), (String) row.get("writes"));
    return tables;
  }

  @Test
  void everyTableOfABusinessSignalsOrSaysWhyNot() throws SQLException {
    try (Connection c = source.getConnection()) {
      var found = tables(c);
      Map<String, String> wanted = new TreeMap<>();
      for (String table : found.keySet()) wanted.put(table, "DELETE INSERT UPDATE");
      for (String table : LiveTable.SILENT.keySet()) wanted.put(table, "");
      for (String table : LiveTable.NEW_ROWS_ONLY) wanted.put(table, "INSERT");
      assertEquals(wanted, found);
    }
  }
}
