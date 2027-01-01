package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The migrations of online payments over a business that has payments (plan PI17, T28). */
@QuarkusTest
class OnlineMigrationTest {
  private static final List<String> LEDGER =
      List.of("payment", "payment_allocation", "payment_void");

  @Inject AgroalDataSource source;

  /** The ledger and the orders it pays, every column of them. */
  private static List<Object> ledger(Connection c) throws SQLException {
    List<Object> rows = new ArrayList<>();
    for (String table : LEDGER)
      rows.add(TestSql.rows(c, "SELECT to_jsonb(t)::text AS row FROM " + table + " t ORDER BY 1"));
    rows.add(TestSql.rows(c, "SELECT to_jsonb(t)::text AS row FROM sales_order t ORDER BY 1"));
    return rows;
  }

  private static void appendOnly(Connection c, String table, String sql) throws SQLException {
    var savepoint = c.setSavepoint();
    var refusal = assertThrows(SQLException.class, () -> TestSql.execute(c, sql), sql);
    assertTrue(refusal.getMessage().contains(table + " is append-only"), refusal.toString());
    c.rollback(savepoint);
  }

  /** What the release before writes: a payment for an order, a use of credit and a mark. */
  private static void writtenByTheReleaseBefore(Connection c, PaymentShop s) throws SQLException {
    long ben = s.ben().id();
    long payment = PaymentFixtures.payment(c, s.tenant(), ben, "100", PaymentShop.TODAY);
    PaymentFixtures.line(c, s.tenant(), ben, payment, s.ben().thousand(), "40");
    long rosas = PaymentFixtures.payment(c, s.tenant(), s.rosa().id(), "50", PaymentShop.TODAY);
    PaymentFixtures.credited(c, s, rosas, s.rosa().fiveHundred(), "50", UUID.randomUUID());
    assertEquals(
        1,
        TestSql.execute(
            c,
            "UPDATE sales_order SET paid = true, paid_at = now() WHERE id = ?",
            s.ben().fiveHundred()));
  }

  // A-M1
  @Test
  void theConnectionsAreAddedAndTheLedgerIsAsItWasAndTheReleaseBeforeStillWrites()
      throws Exception {
    isAddedBesideTheLedger("online_payment_connections", "payment_connection");
  }

  // B-M1
  @Test
  void theSessionsAreAddedAndTheLedgerIsAsItWasAndTheReleaseBeforeStillWrites() throws Exception {
    isAddedBesideTheLedger("online_payment_sessions", "payment_session");
  }

  private void isAddedBesideTheLedger(String migration, String added) throws Exception {
    try (var scratch = MigrationScratch.before(source, migration)) {
      Connection c = scratch.connection();
      var s = PaymentShop.make(c, "online-migration-" + added);
      PaymentFixtures.paidInEveryWay(c, s);
      var before = ledger(c);

      scratch.migrate();

      assertEquals(before, ledger(c));
      assertEquals(List.of(), TestSql.rows(c, "SELECT * FROM " + added));
      for (String table : LEDGER) {
        appendOnly(c, table, "UPDATE " + table + " SET at = now()");
        appendOnly(c, table, "DELETE FROM " + table);
      }
      writtenByTheReleaseBefore(c, s);
    }
  }
}
