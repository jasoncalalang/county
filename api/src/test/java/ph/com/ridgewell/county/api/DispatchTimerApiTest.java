package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.mailer.MockMailbox;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.persistence.SmsConnections;
import ph.com.ridgewell.county.semaphore.FakeSemaphore;

/** The application with its timer on, which every other test has off (plan PI19, B-K1 and 3.5). */
@QuarkusTest
@TestProfile(DispatchTimerApiTest.TimerOn.class)
class DispatchTimerApiTest {
  public static class TimerOn implements QuarkusTestProfile {
    @Override
    public Map<String, String> getConfigOverrides() {
      return Map.of("county.dispatch.every", "0.05S");
    }
  }

  @Inject AgroalDataSource source;
  @Inject MockMailbox mailbox;
  @Inject TestClock clock;
  @Inject SmsConnections connections;
  FakeSemaphore semaphore;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  @Test
  void whatHappensIsMailedWithNobodyAskingForIt() throws SQLException, InterruptedException {
    String address = "owner-" + UUID.randomUUID() + "@example.test";
    try (Connection c = source.getConnection()) {
      EmailFixtures.nothingLeft(source);
      var s = PaymentShop.make(c, "dispatch-timer-" + UUID.randomUUID());
      var now = Instant.now();
      EmailFixtures.owner(c, s, address, now);
      NotificationFixtures.placements(c, s, 1, now);
      long until = System.nanoTime() + 10_000_000_000L;
      while (!sent(c, s) && System.nanoTime() < until) Thread.sleep(20);

      assertEquals(1, mailbox.getMailsSentTo(address).size());
      assertEquals(
          List.of("sent"),
          EmailFixtures.deliveries(c, s.tenant()).stream().map(row -> row.get("state")).toList());
    }
  }

  @Test
  void whatTheBusinessDoesIsTextedWithNobodyAskingForIt()
      throws SQLException, InterruptedException {
    var at = TestClock.manila(PaymentShop.TODAY + "T10:00:00");
    String owner = "dispatch-texts-" + UUID.randomUUID();
    SmsFixtures.nothingLeft(source);
    semaphore.reset();
    clock.pin(at);
    try (Connection c = source.getConnection()) {
      var s = PaymentShop.make(c, owner);
      connections.connect(owner, new Secret(FakeSemaphore.key('d')), null);
      TestSql.execute(c, "UPDATE reseller SET sms = true WHERE id = ?", s.rosa().id());
      TestSql.execute(
          c, "UPDATE sales_order SET status = 'confirmed' WHERE id = ?", s.rosa().placed());
      SmsFixtures.waiting(c, s, s.rosa(), "confirmed", at);
      long until = System.nanoTime() + 10_000_000_000L;
      while (!texted(c, s) && System.nanoTime() < until) Thread.sleep(20);

      assertEquals(true, texted(c, s));
      assertEquals(1, semaphore.texts().size());
    }
  }

  private static boolean texted(Connection c, PaymentShop s) throws SQLException {
    return SmsFixtures.messages(c, s.tenant()).stream()
        .anyMatch(row -> "sent".equals(row.get("state")));
  }

  private static boolean sent(Connection c, PaymentShop s) throws SQLException {
    return EmailFixtures.deliveries(c, s.tenant()).stream()
        .anyMatch(row -> "sent".equals(row.get("state")));
  }
}
