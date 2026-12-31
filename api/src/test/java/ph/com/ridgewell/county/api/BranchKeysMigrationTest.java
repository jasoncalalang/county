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

/** The branch keys migration over a business of the release before it (plan PI15, B-M5). */
@QuarkusTest
class BranchKeysMigrationTest {
  @Inject AgroalDataSource source;

  private static List<Object> rowsOf(Connection c, long tenant) throws SQLException {
    List<Object> rows = new java.util.ArrayList<>();
    for (String table : BranchMigrationTest.PER_BRANCH)
      rows.addAll(
          TestSql.rows(
              c, "SELECT t::text AS r FROM " + table + " t WHERE tenant_id = ? ORDER BY id", tenant));
    return rows;
  }

  @Test
  void aSecondBranchHasLevelsAndACalendarOfItsOwnAndWhatWasThereStays() throws Exception {
    try (var scratch = MigrationScratch.before(source, "branch_keys")) {
      Connection c = scratch.connection();
      var s = BranchMigrationTest.busy(c, "branch-keys", "15:30", "{1,3,5}");
      var before = rowsOf(c, s.tenant());

      scratch.migrate();

      assertEquals(before, rowsOf(c, s.tenant()));
      long cebu = BranchFixtures.cebu(c, s.tenant());
      assertEquals(
          TestSql.one(c, "SELECT count(*) AS n FROM product_variant WHERE tenant_id = ?", s.tenant()),
          TestSql.one(
              c,
              "SELECT count(*) AS n FROM stock_level WHERE branch_id = ? AND on_hand = 0"
                  + " AND reorder_point IS NULL",
              cebu));
      BranchFixtures.closeDay(c, cebu, "2027-12-25");
      BranchFixtures.cutoff(c, cebu, 5, "10:00");
      assertEquals(List.of("2027-12-25", "5=10:00:00"), BranchFixtures.rowsOf(c, cebu));
    }
  }

  // T15: a release older than V27's names no branch, and has to fail.
  @Test
  void aRowOfAReleaseThatKnowsNoBranchIsStoredBeforeAndRefusedAfter() throws Exception {
    try (var scratch = MigrationScratch.before(source, "branch_keys")) {
      Connection c = scratch.connection();
      long tenant = StockShop.make(c, "branch-keys-old").tenant();
      String old =
          "INSERT INTO reseller(tenant_id,name,mobile,token) VALUES (?,'Ana','+639171234599',?)";
      assertEquals(1, TestSql.execute(c, old, tenant, DiscrepancyFixtures.token()));

      scratch.migrate();

      var refusal =
          assertThrows(
              SQLException.class,
              () -> TestSql.execute(c, old, tenant, DiscrepancyFixtures.token()));
      assertTrue(refusal.getMessage().contains("\"branch_id\""), refusal.getMessage());
    }
  }
}
