package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.NotificationFixtures.told;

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
import ph.com.ridgewell.county.persistence.Notices;
import ph.com.ridgewell.county.persistence.Quote;
import ph.com.ridgewell.county.persistence.Reseller;
import ph.com.ridgewell.county.persistence.SalesOrder;

/**
 * Telling members adds no lock to the order paths of ADR 0013 and ADR 0015 (plan PI19, 3.6): a row's
 * keys take a key-share lock on its order and its quote, which waits for no lock those paths take
 * and holds none of them up. So it can close no circle of requests that wait for each other.
 */
@QuarkusTest
class NotificationLockTest {
  private static final Instant AT = Instant.parse("2026-12-31T02:00:00Z");

  @Inject AgroalDataSource source;
  @Inject EntityManager em;
  @Inject Notices notices;

  private record Scene(PaymentShop shop, long quote) {}

  private Scene scene(String name) throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = PaymentShop.make(c, "notification-lock-" + name + "-" + UUID.randomUUID());
      return new Scene(s, NotificationFixtures.sentQuote(c, s, s.rosa().id(), 1));
    }
  }

  /** Takes what an order path takes, as strongly as it does; refused after two seconds of waiting. */
  private static void lockAll(Connection c, Scene scene) throws SQLException {
    TestSql.execute(c, "SET LOCAL lock_timeout = '2s'");
    long tenant = scene.shop().tenant();
    TestSql.rows(c, "SELECT id FROM reseller WHERE tenant_id = ? FOR NO KEY UPDATE", tenant);
    TestSql.rows(c, "SELECT id FROM business WHERE id = ? FOR NO KEY UPDATE", tenant);
    TestSql.rows(c, "SELECT id FROM sales_order WHERE tenant_id = ? FOR NO KEY UPDATE", tenant);
    TestSql.rows(c, "SELECT id FROM quote WHERE tenant_id = ? FOR NO KEY UPDATE", tenant);
  }

  /** Each of the six things told once, in the transaction of the caller, and written. */
  private void tellAll(Scene scene) {
    SalesOrder order = SalesOrder.findById(scene.shop().rosa().placed());
    Quote quote = Quote.findById(scene.quote());
    Reseller reseller = Reseller.findById(scene.shop().rosa().id());
    // Times only, and of rows let go: what is under test is what telling asks of the database.
    em.clear();
    order.cancelledAt = AT;
    quote.acceptedAt = AT;
    quote.declinedAt = AT;
    em.createNativeQuery("SET LOCAL lock_timeout = '2s'").executeUpdate();
    notices.placed(order);
    notices.cancelled(order);
    notices.accepted(quote, order);
    notices.declined(quote, reseller);
    notices.reported(order, AT);
    notices.paidOnline(order, AT);
    em.flush();
  }

  @Test
  void tellingWaitsForNoLockThatAnotherRequestHolds() throws SQLException {
    var scene = scene("waits");
    try (Connection other = source.getConnection()) {
      other.setAutoCommit(false);
      lockAll(other, scene);
      QuarkusTransaction.requiringNew().run(() -> tellAll(scene));
      other.rollback();
      other.setAutoCommit(true);
    }
    assertEquals(
        List.of(
            "order_placed",
            "order_cancelled",
            "quote_accepted",
            "quote_declined",
            "discrepancy_reported",
            "paid_online"),
        told(source, scene.shop()).stream().map(NotificationFixtures.Told::kind).toList());
  }

  @Test
  void whatWasToldHoldsUpNoLockThatAnotherRequestTakes() throws SQLException {
    var scene = scene("holds");
    try (Connection other = source.getConnection()) {
      other.setAutoCommit(false);
      QuarkusTransaction.begin();
      try {
        tellAll(scene);
        QuarkusTransaction.suspendingExisting()
            .call(
                () -> {
                  lockAll(other, scene);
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
