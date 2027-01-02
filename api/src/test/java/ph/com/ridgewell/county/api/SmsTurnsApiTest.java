package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.semaphore.FakeSemaphore.key;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.persistence.SmsConnections;
import ph.com.ridgewell.county.persistence.SmsRound;
import ph.com.ridgewell.county.semaphore.FakeSemaphore;

/** Whose texts are in a round when many businesses have some that wait (plan PI19, C-O7, T5). */
@QuarkusTest
class SmsTurnsApiTest {
  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");
  private static final Instant EARLIER = AT.minusSeconds(600);

  FakeSemaphore semaphore;
  @Inject AgroalDataSource source;
  @Inject TestClock clock;
  @Inject SmsConnections connections;
  @Inject SmsRound round;

  @BeforeEach
  void onTheShopsDay() throws SQLException {
    SmsFixtures.nothingLeft(source);
    semaphore.reset();
    clock.pin(AT);
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  /** A business that is connected and texts Rosa. */
  private PaymentShop texting(Connection c) throws SQLException {
    String owner = "sms-turns-" + UUID.randomUUID();
    var s = PaymentShop.make(c, owner);
    connections.connect(owner, new Secret(key('t')), null);
    TestSql.execute(c, "UPDATE reseller SET sms = true WHERE id = ?", s.rosa().id());
    return s;
  }

  private static long in(Connection c, PaymentShop s, String state) throws SQLException {
    return SmsFixtures.messages(c, s.tenant()).stream()
        .filter(text -> text.get("state").equals(state))
        .count();
  }

  // What is only closed costs Semaphore nothing, so it leaves the twenty to what is sent.
  @Test
  void theTextsThatAreNotSentTakeNoPlaceOfOneThatIs() throws SQLException {
    try (Connection c = source.getConnection()) {
      for (int business = 1; business <= 20; business++) {
        var notConnected = PaymentShop.make(c, "sms-turns-" + UUID.randomUUID());
        for (int text = 1; text <= 2; text++)
          SmsFixtures.waiting(c, notConnected, notConnected.rosa(), "cancelled", EARLIER);
      }
      var one = texting(c);
      SmsFixtures.waiting(c, one, one.rosa(), "cancelled", AT);

      assertEquals(0, round.run());

      assertEquals(1, in(c, one, "sent"));
      assertEquals(
          0,
          TestSql.rows(c, "SELECT id FROM sms_message WHERE state = 'pending'").size(),
          "texts that are only to be closed were left for the next round");
    }
  }

  @Test
  void aRoundSeesToAThousandTextsAtMost() throws SQLException {
    try (Connection c = source.getConnection()) {
      var notConnected = PaymentShop.make(c, "sms-turns-" + UUID.randomUUID());
      TestSql.execute(
          c,
          "INSERT INTO sms_message(tenant_id,reseller_id,order_id,kind,state,at,not_before)"
              + " SELECT ?, ?, ?, 'cancelled', 'pending', t, t"
              + " FROM (SELECT ?::timestamptz AS t, generate_series(1, 1001)) AS texts",
          notConnected.tenant(),
          notConnected.rosa().id(),
          notConnected.rosa().placed(),
          Timestamp.from(AT));

      assertEquals(0, round.run());
      assertEquals(1, in(c, notConnected, "pending"));
      assertEquals(0, round.run());
      assertEquals(0, in(c, notConnected, "pending"));
    }
  }
}
