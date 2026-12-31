package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Production runs as stored (plan PI13, B3): what the database holds and refuses. */
@QuarkusTest
class ProductionSchemaTest {
  @Inject AgroalDataSource source;

  @BeforeEach
  void theSchemaHasRuns() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "production_run");
      TestSql.requireTable(c, "production_run_line");
    }
  }

  private static final String RUN =
      "INSERT INTO production_run(tenant_id,branch_id,variant_id,product_name,variant_label,"
          + "unit_name,produced,yield,actor_user_id,at,idempotency_key) SELECT id, "
          + TestSql.firstBranch("business.id")
          + ", ?, 'Tocino', '250 g',"
          + " 'Pack', ?::numeric, 48, owner_user_id, now(), ? FROM business WHERE id = ?";

  private static final String LINE =
      "INSERT INTO production_run_line(tenant_id,run_id,ingredient_variant_id,product_name,"
          + "variant_label,unit_name,planned,used) VALUES (?,?,?,'Pork','','Kilo',?::numeric,"
          + "?::numeric)";

  private static final String MOVE =
      "INSERT INTO stock_movement(tenant_id,branch_id,variant_id,lot_id,change,on_hand_after,"
          + "reason,production_run_id,actor_user_id,at) SELECT id, "
          + TestSql.firstBranch("business.id")
          + ", ?, ?, ?::numeric, 0, ?, ?, owner_user_id, now() FROM business WHERE id = ?";

  private static void refused(Connection c, String rule, String sql, Object... args) {
    var refusal = assertThrows(SQLException.class, () -> TestSql.execute(c, sql, args), sql);
    assertTrue(refusal.getMessage().contains(rule), "refused by another rule: " + refusal);
  }

  private static StockShop shop(Connection c) throws SQLException {
    return StockShop.make(c, "production-schema-" + UUID.randomUUID());
  }

  /** A run of 96 of the shop's small variant; its id. */
  private static long run(Connection c, StockShop s) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c, RUN + " RETURNING id", s.small(), "96", UUID.randomUUID(), s.tenant()));
  }

  @Test
  void aRunAndItsLinesAreNeverChangedOrRemoved() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long run = run(c, s);
      TestSql.execute(c, LINE, s.tenant(), run, s.loose(), "20", "20");
      refused(
          c, "production_run is append-only",
          "UPDATE production_run SET produced = 1 WHERE id = ?", run);
      refused(
          c, "production_run_line is append-only",
          "UPDATE production_run_line SET used = 1 WHERE run_id = ?", run);
      refused(
          c, "production_run_line is append-only",
          "DELETE FROM production_run_line WHERE run_id = ?", run);
      refused(c, "production_run is append-only", "DELETE FROM production_run WHERE id = ?", run);
      refused(c, "production_run_line is append-only", "TRUNCATE production_run_line");
      refused(c, "is append-only", "TRUNCATE production_run CASCADE");
    }
  }

  @Test
  void aRunMakesSomethingUnderAKeyOfItsOwnInTheBusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      var other = shop(c);
      UUID key = UUID.randomUUID();
      refused(c, "production_run_produced_check", RUN, s.small(), "0", key, s.tenant());
      refused(c, "production_run_produced_check", RUN, s.small(), "-1", key, s.tenant());
      assertEquals(1, TestSql.execute(c, RUN, s.small(), "0.001", key, s.tenant()));
      refused(c, "production_run_key_unique", RUN, s.large(), "5", key, s.tenant());
      assertEquals(1, TestSql.execute(c, RUN, other.small(), "9999999.999", key, other.tenant()));
      refused(
          c, "null value in column \"idempotency_key\"", RUN, s.small(), "5", null, s.tenant());
    }
  }

  @Test
  void aRunNamesAnIngredientOnceAndNeverLessThanNoneOfIt() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long run = run(c, s);
      refused(
          c, "production_run_line_used_check",
          LINE, s.tenant(), run, s.loose(), "20", "-0.001");
      refused(
          c, "production_run_line_planned_check",
          LINE, s.tenant(), run, s.loose(), "-0.001", "20");
      // 9 999 999.999 of an ingredient for each 0.001, of which as many are made.
      assertEquals(
          1,
          TestSql.execute(
              c, LINE, s.tenant(), run, s.loose(), "99999999980000000.001", "0"));
      refused(
          c, "production_run_line_ingredient_once",
          LINE, s.tenant(), run, s.loose(), "20", "20");
    }
  }

  @Test
  void whatARunMovedNamesItAndNothingElseDoes() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long run = run(c, s);
      for (String ofARun : new String[] {"produced", "used"})
        refused(c, "stock_movement_run_check", MOVE, s.small(), null, "1", ofARun, null, s.tenant());
      for (String other : new String[] {"received", "count", "lotted"})
        refused(c, "stock_movement_run_check", MOVE, s.small(), null, "1", other, run, s.tenant());
      assertEquals(
          1, TestSql.execute(c, MOVE, s.small(), null, "96", "produced", run, s.tenant()));
      assertEquals(1, TestSql.execute(c, MOVE, s.loose(), null, "-20", "used", run, s.tenant()));
    }
  }

  @Test
  void aRunMovesALotOnceAndWhatIsInNoneOnce() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long run = run(c, s);
      long lot = StockShop.lot(c, s.loose(), "A1", null, "5");
      for (Long of : new Long[] {null, lot}) {
        assertEquals(1, TestSql.execute(c, MOVE, s.loose(), of, "-2", "used", run, s.tenant()));
        refused(
            c, "stock_movement_one_of_a_run", MOVE, s.loose(), of, "-3", "used", run, s.tenant());
      }
      long second = run(c, s);
      assertEquals(1, TestSql.execute(c, MOVE, s.loose(), lot, "-3", "used", second, s.tenant()));
    }
  }

  @Test
  void aRunItsLinesAndWhatItMovedAreOfOneBusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      var a = shop(c);
      var b = shop(c);
      refused(
          c, "production_run_tenant_id_variant_id_fkey",
          RUN, b.small(), "96", UUID.randomUUID(), a.tenant());
      long ofA = run(c, a);
      refused(
          c, "production_run_line_tenant_id_ingredient_variant_id_fkey",
          LINE, a.tenant(), ofA, b.loose(), "20", "20");
      refused(
          c, "production_run_line_tenant_id_run_id_fkey",
          LINE, b.tenant(), ofA, b.loose(), "20", "20");
      refused(
          c, "stock_movement_tenant_id_production_run_id_fkey",
          MOVE, b.loose(), null, "-20", "used", ofA, b.tenant());
      assertEquals(1, TestSql.execute(c, LINE, a.tenant(), ofA, a.loose(), "20", "20"));
    }
  }
}
