package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The purchasing migration over a business of the release before it, and the receipts migration over
 * what that release wrote (plan PI14, M0 and M6).
 */
@QuarkusTest
class PurchaseMigrationTest {
  @Inject AgroalDataSource source;

  private static Object nextNumber(Connection c, long business) throws SQLException {
    return TestSql.one(
            c, "SELECT next_purchase_number AS n FROM business WHERE id = ?", business)
        .get("n");
  }

  /** The fixture names no column of this migration, so it writes as the previous release does. */
  @Test
  void everyBusinessStartsAtNumberOneAndSoDoesOneThePreviousReleaseMakes() throws Exception {
    try (var scratch = MigrationScratch.before(source, "purchasing")) {
      Connection c = scratch.connection();
      long before = StockShop.make(c, "purchase-migration-before").tenant();

      scratch.migrate();

      assertEquals(1L, nextNumber(c, before));
      long after = StockShop.make(c, "purchase-migration-after").tenant();
      assertEquals(1L, nextNumber(c, after));
    }
  }

  /** Every movement and every purchase order there is, by id. */
  private static List<Object> kept(Connection c) throws SQLException {
    List<Object> kept = new ArrayList<>();
    for (String columns :
        List.of(
            "id, reason, change, lot_id, order_id, production_run_id FROM stock_movement",
            "id, number, status, supplier_name, closed_at FROM purchase_order"))
      kept.addAll(TestSql.rows(c, "SELECT " + columns + " ORDER BY id"));
    return kept;
  }

  private static final String MOVED =
      "INSERT INTO stock_movement(tenant_id,variant_id,change,on_hand_after,reason,actor_user_id,"
          + "at) SELECT id, ?, 5, 5, 'received', owner_user_id, now() FROM business WHERE id = ?";

  // M6: a rollback, or a pod of the previous release beside this one's
  @Test
  void whatWasMovedAndOrderedIsKeptAndAMovementThatNamesNoReceiptIsStillWritten()
      throws Exception {
    try (var scratch = MigrationScratch.before(source, "purchase_receipts")) {
      Connection c = scratch.connection();
      var s = StockShop.make(c, "purchase-receipts-migration");
      StockShop.track(c, s.small(), "0");
      StockShop.lot(c, s.small(), "A1", "2027-02-20", "5");
      TestSql.execute(c, MOVED, s.small(), s.tenant());
      long supplier = PurchaseFixtures.supplier(c, s.tenant(), "Acme");
      PurchaseFixtures.order(c, s.tenant(), supplier, s.small(), "ordered");
      PurchaseFixtures.order(c, s.tenant(), supplier, s.small(), "cancelled");
      var before = kept(c);
      assertEquals(4, before.size());

      scratch.migrate();

      assertEquals(before, kept(c));
      assertEquals(1, TestSql.execute(c, MOVED, s.small(), s.tenant()));
    }
  }
}
