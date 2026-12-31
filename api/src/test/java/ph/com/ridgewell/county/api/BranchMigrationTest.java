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
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The branches migration over two businesses of the release before it (plan PI15, A-M0). */
@QuarkusTest
class BranchMigrationTest {
  @Inject AgroalDataSource source;

  /** The tables whose rows are at a branch. */
  static final List<String> PER_BRANCH =
      List.of(
          "reseller", "sales_order", "stock_level", "stock_movement", "cutoff_override",
          "delivery_blackout", "production_run", "purchase_order");

  /** A business with a row in each of those tables, open orders and a receipt among them. */
  private static StockShop busy(Connection c, String subject, String cutoff, String days)
      throws SQLException {
    var s = StockShop.make(c, subject);
    TestSql.execute(
        c,
        "UPDATE business SET cutoff = ?::time, delivery_days = ?::int[] WHERE id = ?",
        cutoff,
        days,
        s.tenant());
    StockShop.fourOfTwentyGoodToTheThirteenth(c, s);
    s.order(c, s.ben(), 2, "delivered", StockShop.line(s.putoPack(), "3"));
    CalendarFixtures.cutoff(c, s.tenant(), 5, "11:00");
    CalendarFixtures.closeDay(c, s.tenant(), "2027-12-25", "Christmas");
    TestSql.execute(
        c,
        "INSERT INTO production_run(tenant_id,variant_id,product_name,variant_label,unit_name,"
            + "produced,actor_user_id,at,idempotency_key) SELECT id, ?, 'Puto', '', 'Pack', 5,"
            + " owner_user_id, now(), ? FROM business WHERE id = ?",
        s.plain(),
        UUID.randomUUID(),
        s.tenant());
    long owner =
        ((Number)
                TestSql.one(c, "SELECT owner_user_id AS u FROM business WHERE id = ?", s.tenant())
                    .get("u"))
            .longValue();
    long supplier = PurchaseFixtures.supplier(c, s.tenant(), "Acme");
    long order = PurchaseFixtures.order(c, s.tenant(), supplier, s.small(), "ordered");
    PurchaseFixtures.receipt(c, PurchaseFixtures.lineOf(c, order), owner, "4");
    return s;
  }

  private static void isMainAlone(Connection c, long tenant, String cutoff, String days)
      throws SQLException {
    assertEquals(
        List.of("Main " + cutoff + " " + days + " open"),
        TestSql.rows(
                c,
                "SELECT name || ' ' || cutoff || ' ' || delivery_days::text || CASE WHEN active"
                    + " THEN ' open' ELSE ' closed' END AS b FROM branch WHERE tenant_id = ?",
                tenant)
            .stream()
            .map(row -> row.get("b"))
            .toList());
    for (String table : PER_BRANCH) {
      var rows =
          TestSql.one(
              c,
              "SELECT count(*) AS n, count(*) FILTER (WHERE t.branch_id = b.id) AS named FROM "
                  + table
                  + " t JOIN branch b ON b.tenant_id = t.tenant_id WHERE t.tenant_id = ?",
              tenant);
      assertTrue((Long) rows.get("n") > 0, "no row of " + table + " to look at");
      assertEquals(rows.get("n"), rows.get("named"), table);
    }
  }

  @Test
  void everyBusinessHasOneBranchLikeItselfAndEveryRowNamesIt() throws Exception {
    try (var scratch = MigrationScratch.before(source, "branches")) {
      Connection c = scratch.connection();
      var a = busy(c, "branch-migration-a", "15:30", "{1,3,5}");
      var b = busy(c, "branch-migration-b", "09:00", "{6,7}");

      scratch.migrate();

      isMainAlone(c, a.tenant(), "15:30:00", "{1,3,5}");
      isMainAlone(c, b.tenant(), "09:00:00", "{6,7}");
    }
  }

  // T20: the ledgers are written once by the backfill, and not again after it.
  @Test
  void whatIsAppendOnlyIsSoAfterTheBackfill() throws Exception {
    for (String table : List.of("stock_movement", "production_run"))
      try (var scratch = MigrationScratch.before(source, "branches")) {
        Connection c = scratch.connection();
        busy(c, "branch-ledgers", "16:00", "{1}");

        scratch.migrate();

        assertEquals(
            0L,
            TestSql.one(
                    c,
                    "SELECT count(*) AS n FROM pg_trigger WHERE tgrelid = ?::regclass AND"
                        + " tgenabled = 'D'",
                    table)
                .get("n"),
            table + " has a trigger that is off");
        var refusal =
            assertThrows(
                SQLException.class,
                () -> TestSql.execute(c, "UPDATE " + table + " SET branch_id = branch_id"));
        assertTrue(
            refusal.getMessage().contains(table + " is append-only"), refusal.getMessage());
      }
  }
}
