package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.persistence.SalesOrder;
import ph.com.ridgewell.county.persistence.SmsQueue;

/**
 * A text is made in the transaction of a confirm or a cancel, which holds the order (plan PI19, 3.6,
 * T25). It waits for no lock that another request holds and holds none of them up, so it can close no
 * circle of requests that wait for each other.
 */
@QuarkusTest
class SmsLockTest {
  private static final Instant AT = Instant.parse("2026-12-31T02:00:00Z");

  @Inject AgroalDataSource source;
  @Inject EntityManager em;
  @Inject SmsQueue queue;

  private PaymentShop texted() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = PaymentShop.make(c, "sms-lock-" + UUID.randomUUID());
      SmsFixtures.texted(c, s.tenant(), s.rosa().id());
      return s;
    }
  }

  /** What an order path, a reseller's switch or a connecting takes, as strongly as it does. */
  private static void lockAll(Connection c, PaymentShop s) throws SQLException {
    TestSql.execute(c, "SET LOCAL lock_timeout = '2s'");
    TestSql.rows(c, "SELECT id FROM reseller WHERE tenant_id = ? FOR NO KEY UPDATE", s.tenant());
    TestSql.rows(c, "SELECT id FROM business WHERE id = ? FOR NO KEY UPDATE", s.tenant());
    TestSql.rows(c, "SELECT id FROM sales_order WHERE tenant_id = ? FOR NO KEY UPDATE", s.tenant());
    TestSql.rows(
        c, "SELECT id FROM sms_connection WHERE tenant_id = ? FOR NO KEY UPDATE", s.tenant());
  }

  /** Both texts, in the transaction of the caller, and written. */
  private void tellBoth(PaymentShop s) {
    SalesOrder order = SalesOrder.findById(s.rosa().placed());
    em.clear();
    order.confirmedAt = AT;
    order.cancelledAt = AT;
    em.createNativeQuery("SET LOCAL lock_timeout = '2s'").executeUpdate();
    queue.confirmed(order);
    queue.cancelled(order);
    em.flush();
  }

  @Test
  void makingATextWaitsForNoLockThatAnotherRequestHolds() throws SQLException {
    var s = texted();
    try (Connection other = source.getConnection()) {
      other.setAutoCommit(false);
      lockAll(other, s);
      QuarkusTransaction.requiringNew().run(() -> tellBoth(s));
      other.rollback();
      other.setAutoCommit(true);
      assertEquals(
          List.of("confirmed", "cancelled"),
          SmsFixtures.messages(other, s.tenant()).stream().map(text -> text.get("kind")).toList());
    }
  }

  @Test
  void aTextThatWasMadeHoldsUpNoLockThatAnotherRequestTakes() throws SQLException {
    var s = texted();
    try (Connection other = source.getConnection()) {
      other.setAutoCommit(false);
      QuarkusTransaction.begin();
      try {
        tellBoth(s);
        QuarkusTransaction.suspendingExisting()
            .call(
                () -> {
                  lockAll(other, s);
                  other.rollback();
                  other.setAutoCommit(true);
                  return null;
                });
      } finally {
        QuarkusTransaction.rollback();
      }
    }
  }
}
