package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The variants migration over rows that exist before it runs (plan PI10, M5). */
@QuarkusTest
class VariantMigrationTest {
  @Inject AgroalDataSource source;

  private static final List<String> LINES =
      List.of("order_line", "quote_line", "discrepancy_line");

  /**
   * A business with three products and a line of each kind, written by the release before units and
   * completed by the triggers of the one before this.
   */
  private static long business(Connection c) throws SQLException {
    TestSql.execute(c, "SET CONSTRAINTS ALL IMMEDIATE");
    return UnitMigrationTest.business(c, "variants");
  }

  private static List<Object> values(Connection c, String sql, Object... args) throws SQLException {
    return TestSql.rows(c, sql, args).stream().map(row -> row.get("v")).toList();
  }

  @Test
  void theRowsTheReleaseBeforeUnitsWroteMigrateWithNoLabel() throws Exception {
    try (var scratch = MigrationScratch.before(source, "variants")) {
      Connection c = scratch.connection();
      long tenant = business(c);

      scratch.migrate();

      assertEquals(
          List.of("Hamonado pack  true", "Rice kg  true", "Bun pc  true"),
          values(
              c,
              "SELECT p.name || ' ' || u.name || ' ' || v.label || ' ' || v.active AS v FROM"
                  + " product p JOIN unit u ON u.id = p.unit_id JOIN product_variant v ON"
                  + " v.product_id = p.id WHERE p.tenant_id = ? ORDER BY p.id",
              tenant));
      for (String table : LINES)
        assertEquals(
            List.of("Hamonado pack false ", "Rice kg true ", "Bun kg true "),
            values(
                c,
                "SELECT l.product_name || ' ' || l.unit_name || ' ' || l.fractional || ' ' ||"
                    + " l.variant_label AS v FROM "
                    + table
                    + " l JOIN selling_unit s ON s.id = l.selling_unit_id WHERE l.tenant_id = ?"
                    + " ORDER BY l.id",
                tenant),
            table);
      for (String table : List.of("order_line", "quote_line"))
        assertEquals(
            List.of("pack", "kg", "kg"),
            values(
                c, "SELECT base_unit_name AS v FROM " + table + " WHERE tenant_id = ? ORDER BY id",
                tenant),
            table);
      var refusal =
          assertThrows(
              SQLException.class,
              () -> TestSql.execute(c, "UPDATE discrepancy_line SET contains = 2"));
      assertTrue(refusal.getMessage().contains("append-only"), refusal.toString());
    }
  }

  /** Puts something there that the migration refuses, saying so; then takes it away. */
  private static void stops(MigrationScratch scratch, String saying, String... statements)
      throws Exception {
    Connection c = scratch.connection();
    var clean = c.setSavepoint();
    for (String sql : statements) TestSql.execute(c, sql);
    var met = c.setSavepoint();
    var refusal = assertThrows(SQLException.class, scratch::migrate, saying);
    assertTrue(refusal.getMessage().contains(saying), refusal.toString());
    c.rollback(met);
    assertEquals(
        List.of(),
        values(
            c,
            "SELECT table_name || ' ' || column_name AS v FROM information_schema.columns WHERE"
                + " table_schema = current_schema() AND (table_name || ' ' || column_name) IN"
                + " ('product_variant label', 'order_line variant_label',"
                + " 'audit_entry variant_id')"),
        "part of the migration was applied");
    c.rollback(clean);
  }

  @Test
  void aRowNoTriggerCompletedStopsTheMigrationAndNamesItsTable() throws Exception {
    try (var scratch = MigrationScratch.before(source, "variants")) {
      Connection c = scratch.connection();
      business(c);
      String one = " = NULL WHERE product_name = 'Rice'";
      for (String column : List.of("selling_unit_id", "fractional", "base_unit_name"))
        stops(
            scratch, "order_line has a row without its unit", "UPDATE order_line SET " + column + one);
      stops(
          scratch,
          "quote_line has a row without its unit",
          "UPDATE quote_line SET base_unit_name" + one);
      stops(
          scratch,
          "discrepancy_line has a row without its unit",
          "ALTER TABLE discrepancy_line DISABLE TRIGGER discrepancy_line_append_only",
          "UPDATE discrepancy_line SET fractional" + one,
          "ALTER TABLE discrepancy_line ENABLE TRIGGER discrepancy_line_append_only");
      String alone = "ALTER TABLE product DISABLE TRIGGER USER";
      stops(
          scratch,
          "product has a row without a unit_id",
          alone,
          "INSERT INTO product(tenant_id,name,unit,price) SELECT id, 'Tocino', 'pack', 110 FROM"
              + " business");
      String tocino =
          "INSERT INTO product(tenant_id,name,unit,unit_id,price) SELECT tenant_id, 'Tocino',"
              + " 'pack', id, 110 FROM unit WHERE code = 'pack'";
      stops(scratch, "product has a row without a variant", alone, tocino);
      stops(
          scratch,
          "product_variant has a row without a base selling unit",
          alone,
          tocino,
          "INSERT INTO product_variant(tenant_id,product_id) SELECT tenant_id, id FROM product"
              + " WHERE name = 'Tocino'");
    }
  }

  /** V19 replaced it; a database that came another way may still have it. */
  @Test
  void aLineTriggerLeftOverFromTheUnitsReleaseIsGoneAfterIt() throws Exception {
    try (var scratch = MigrationScratch.before(source, "variants")) {
      Connection c = scratch.connection();
      TestSql.execute(
          c,
          "CREATE FUNCTION line_fill_unit() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RETURN NEW;"
              + " END;'");
      for (String table : LINES)
        TestSql.execute(
            c,
            "CREATE TRIGGER line_fill_unit BEFORE INSERT ON "
                + table
                + " FOR EACH ROW EXECUTE FUNCTION line_fill_unit()");

      scratch.migrate();

      assertEquals(
          List.of(),
          values(
              c,
              "SELECT proname AS v FROM pg_proc WHERE pronamespace = current_schema()::regnamespace"
                  + " AND proname LIKE 'line_fill%'"));
    }
  }
}
