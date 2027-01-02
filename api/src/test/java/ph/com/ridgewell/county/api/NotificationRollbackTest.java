package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.NotificationFixtures.told;

import io.agroal.api.AgroalDataSource;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.persistence.Notices;
import ph.com.ridgewell.county.persistence.SalesOrder;

/** A notification is of its event's transaction and goes with it (plan PI19, A-T1, T16). */
@QuarkusTest
class NotificationRollbackTest {
  @Inject AgroalDataSource source;
  @Inject Notices notices;

  @Test
  void whatATransactionToldGoesWhenItRollsBackAndStaysWhenItCommits() throws SQLException {
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, "notification-rollback-" + UUID.randomUUID());
    }
    QuarkusTransaction.begin();
    try {
      notices.placed(SalesOrder.findById(s.rosa().placed()));
      assertEquals(1, told(source, s).size(), "told in the transaction");
    } finally {
      QuarkusTransaction.rollback();
    }
    assertEquals(List.of(), told(source, s));

    QuarkusTransaction.requiringNew()
        .run(() -> notices.placed(SalesOrder.findById(s.rosa().placed())));
    assertEquals(1, told(source, s).size());
  }
}
