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

/** Receipts of purchase orders as stored (plan PI14, M5 and M7): what the database refuses. */
@QuarkusTest
class ReceivingSchemaTest {
  @Inject AgroalDataSource source;

  @BeforeEach
  void theSchemaHasReceipts() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "purchase_receipt");
      TestSql.requireTable(c, "purchase_receipt_line");
    }
  }

  private static final String RECEIPT =
      "INSERT INTO purchase_receipt(tenant_id,po_id,actor_user_id,at,idempotency_key) SELECT id,"
          + " ?, owner_user_id, now(), ? FROM business WHERE id = ?";

  private static final String LINE =
      "INSERT INTO purchase_receipt_line(tenant_id,receipt_id,po_line_id,base_quantity,lot_code,"
          + "expires_on) VALUES (?,?,?,?::numeric,?,?::date)";

  private static final String MOVE =
      "INSERT INTO stock_movement(tenant_id,branch_id,variant_id,lot_id,change,on_hand_after,"
          + "reason,purchase_receipt_id,actor_user_id,at) SELECT id, "
          + TestSql.firstBranch("business.id")
          + ", ?, ?, ?::numeric, 0, ?, ?, owner_user_id, now() FROM business WHERE id = ?";

  /** As the previous release cancels one, which knows no receipts. */
  private static final String CANCEL =
      "UPDATE purchase_order SET status = 'cancelled', closed_by_user_id = created_by_user_id,"
          + " closed_at = now() WHERE id = ?";

  private static void refused(Connection c, String rule, String sql, Object... args) {
    var refusal = assertThrows(SQLException.class, () -> TestSql.execute(c, sql, args), sql);
    assertTrue(refusal.getMessage().contains(rule), "refused by another rule: " + refusal);
  }

  /** A shop with 10 Pack of its small variant ordered of Acme. */
  private record Buyer(StockShop shop, long supplier, long order, long line) {
    long tenant() {
      return shop.tenant();
    }
  }

  private static Buyer buyer(Connection c) throws SQLException {
    var shop = StockShop.make(c, "receiving-schema-" + UUID.randomUUID());
    long supplier = PurchaseFixtures.supplier(c, shop.tenant(), "Acme");
    long order = PurchaseFixtures.order(c, shop.tenant(), supplier, shop.small(), "ordered");
    return new Buyer(shop, supplier, order, PurchaseFixtures.lineOf(c, order));
  }

  private static long receipt(Connection c, Buyer b) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c, RECEIPT + " RETURNING id", b.order(), UUID.randomUUID(), b.tenant()));
  }

  @Test
  void aKeyReceivesOnceInABusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      var a = buyer(c);
      var b = buyer(c);
      var key = UUID.randomUUID();
      assertEquals(1, TestSql.execute(c, RECEIPT, a.order(), key, a.tenant()));
      refused(c, "purchase_receipt_key_unique", RECEIPT, a.order(), key, a.tenant());
      assertEquals(1, TestSql.execute(c, RECEIPT, b.order(), key, b.tenant()));
      refused(c, "null value in column \"idempotency_key\"", RECEIPT, a.order(), null, a.tenant());
    }
  }

  @Test
  void aReceiptHasSomeOfALineOnceForEachLot() throws SQLException {
    try (Connection c = source.getConnection()) {
      var b = buyer(c);
      long t = b.tenant();
      long receipt = receipt(c, b);
      long line = b.line();
      refused(
          c, "purchase_receipt_line_base_quantity_check", LINE, t, receipt, line, "0", "", null);
      refused(
          c, "purchase_receipt_line_base_quantity_check", LINE, t, receipt, line, "-1", "", null);
      for (Object[] lot :
          new Object[][] {{"", null}, {"A1", null}, {"A1", "2027-02-20"}, {"", "2027-02-20"}})
        assertEquals(1, TestSql.execute(c, LINE, t, receipt, line, "1", lot[0], lot[1]));
      for (Object[] twice :
          new Object[][] {{"", null}, {"a1", null}, {"a1", "2027-02-20"}, {"", "2027-02-20"}})
        refused(
            c, "purchase_receipt_line_lot_once",
            LINE, t, receipt, line, "1", twice[0], twice[1]);
      assertEquals(1, TestSql.execute(c, LINE, t, receipt(c, b), line, "9999999.999", "a1", null));
    }
  }

  @Test
  void aReceiptItsLinesAndWhatItMovedAreOfOneBusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      var a = buyer(c);
      var b = buyer(c);
      refused(
          c, "purchase_receipt_tenant_id_po_id_fkey",
          RECEIPT, b.order(), UUID.randomUUID(), a.tenant());
      long ofA = receipt(c, a);
      refused(
          c, "purchase_receipt_line_tenant_id_po_line_id_fkey",
          LINE, a.tenant(), ofA, b.line(), "1", "", null);
      refused(
          c, "purchase_receipt_line_tenant_id_receipt_id_fkey",
          LINE, b.tenant(), ofA, b.line(), "1", "", null);
      refused(
          c, "stock_movement_tenant_id_purchase_receipt_id_fkey",
          MOVE, b.shop().small(), null, "1", "received", ofA, b.tenant());
      assertEquals(1, TestSql.execute(c, LINE, a.tenant(), ofA, a.line(), "1", "", null));
    }
  }

  @Test
  void aReceiptAndItsLinesAreNeverChangedOrRemoved() throws SQLException {
    try (Connection c = source.getConnection()) {
      var b = buyer(c);
      long receipt = receipt(c, b);
      TestSql.execute(c, LINE, b.tenant(), receipt, b.line(), "1", "", null);
      refused(
          c, "purchase_receipt is append-only",
          "UPDATE purchase_receipt SET reference = 'DR 9' WHERE id = ?", receipt);
      refused(
          c, "purchase_receipt_line is append-only",
          "UPDATE purchase_receipt_line SET base_quantity = 2 WHERE receipt_id = ?", receipt);
      refused(
          c, "purchase_receipt_line is append-only",
          "DELETE FROM purchase_receipt_line WHERE receipt_id = ?", receipt);
      refused(
          c, "purchase_receipt is append-only",
          "DELETE FROM purchase_receipt WHERE id = ?", receipt);
      refused(c, "purchase_receipt_line is append-only", "TRUNCATE purchase_receipt_line");
      refused(c, "is append-only", "TRUNCATE purchase_receipt CASCADE");
    }
  }

  @Test
  void onlyWhatWasReceivedNamesAReceiptAndEachLotOfAVariantOnce() throws SQLException {
    try (Connection c = source.getConnection()) {
      var b = buyer(c);
      var s = b.shop();
      long receipt = receipt(c, b);
      for (String other : new String[] {"count", "returned", "opening", "lotted"})
        refused(
            c, "stock_movement_receipt_check",
            MOVE, s.small(), null, "1", other, receipt, s.tenant());
      long lot = StockShop.lot(c, s.small(), "A1", null, "5");
      for (Long of : new Long[] {null, lot}) {
        assertEquals(
            1, TestSql.execute(c, MOVE, s.small(), of, "1", "received", receipt, s.tenant()));
        refused(
            c, "stock_movement_one_of_a_receipt",
            MOVE, s.small(), of, "1", "received", receipt, s.tenant());
      }
      for (int byHand = 0; byHand < 2; byHand++)
        assertEquals(
            1, TestSql.execute(c, MOVE, s.small(), lot, "1", "received", null, s.tenant()));
    }
  }

  private static Object statusOf(Connection c, long order) throws SQLException {
    return TestSql.one(c, "SELECT status FROM purchase_order WHERE id = ?", order).get("status");
  }

  // M7
  @Test
  void aPurchaseOrderWithAReceiptIsNotCancelledByAReleaseThatKnowsNone() throws SQLException {
    try (Connection c = source.getConnection()) {
      var b = buyer(c);
      receipt(c, b);
      var before = TestSql.one(c, "SELECT * FROM purchase_order WHERE id = ?", b.order());
      refused(c, "a purchase order with a receipt is not cancelled", CANCEL, b.order());
      assertEquals(
          before, TestSql.one(c, "SELECT * FROM purchase_order WHERE id = ?", b.order()));

      for (String status : new String[] {"ordered", "draft"}) {
        long none =
            PurchaseFixtures.order(c, b.tenant(), b.supplier(), b.shop().small(), status);
        assertEquals(1, TestSql.execute(c, CANCEL, none));
        assertEquals("cancelled", statusOf(c, none));
      }
    }
  }

  // M7
  @Test
  void aPurchaseOrderWithAReceiptIsStillClosedByThatRelease() throws SQLException {
    try (Connection c = source.getConnection()) {
      var b = buyer(c);
      receipt(c, b);
      assertEquals(
          1, TestSql.execute(c, CANCEL.replace("'cancelled'", "'closed'"), b.order()));
      assertEquals("closed", statusOf(c, b.order()));
    }
  }
}
