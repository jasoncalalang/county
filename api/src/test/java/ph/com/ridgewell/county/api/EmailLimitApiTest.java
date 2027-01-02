package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.mailer.MockMailbox;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.persistence.EmailRound;

/** How much email one reseller can cause in a day (plan PI19, B-L1 and T4). */
@QuarkusTest
class EmailLimitApiTest {
  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;
  @Inject MockMailbox mailbox;
  @Inject EmailRound round;

  @BeforeEach
  void onTheShopsDay() throws SQLException {
    EmailFixtures.nothingLeft(source);
    mailbox.clear();
    clock.pin(AT);
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private static PaymentShop shop(Connection c) throws SQLException {
    var s = PaymentShop.make(c, "email-limit-" + UUID.randomUUID());
    EmailFixtures.owner(c, s, "owner-" + UUID.randomUUID() + "@example.test", AT);
    return s;
  }

  @Test
  void aLinkThatPlacesAndCancelsWithoutEndMakesTenEmails() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      for (int i = 0; i < 6; i++) {
        long order = NotificationApi.placed(s.rosa().token(), s.ham());
        NotificationApi.cancel(s.rosa().token(), order).then().statusCode(200);
      }

      assertEquals(0, round.run());

      assertEquals(10, mailbox.getTotalMessagesSent());
      assertEquals(12, NotificationFixtures.rows(c, s.tenant()).size());
      assertEquals(0, EmailFixtures.waiting(c, s.tenant()));

      NotificationFixtures.placements(c, s.ben(), 1, AT);
      assertEquals(0, round.run());
      assertEquals(11, mailbox.getTotalMessagesSent());
    }
  }

  // T4: what one link does, beyond its ten too, holds up no email of anybody else.
  @Test
  void manyEventsOfOneResellerHoldUpNoOtherBusiness() throws SQLException {
    String other = "other-" + UUID.randomUUID() + "@example.test";
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      NotificationFixtures.placements(c, s, 200, AT);
      var second = PaymentShop.make(c, "email-limit-" + UUID.randomUUID());
      EmailFixtures.owner(c, second, other, AT);
      NotificationFixtures.placements(c, second, 1, AT);

      assertEquals(0, round.run());

      assertEquals(1, mailbox.getMailsSentTo(other).size());
      assertEquals(11, mailbox.getTotalMessagesSent());
      assertEquals(0, EmailFixtures.waiting(c, s.tenant()));
    }
  }

  @Test
  void theDayIsManilasAndTheNextOneBeginsAgain() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      var midnight = TestClock.manila("2027-01-01T00:00:00");
      NotificationFixtures.placements(c, s, 1, TestClock.manila("2026-12-30T23:59:59"));
      NotificationFixtures.placements(c, s, 1, TestClock.manila("2026-12-31T00:00:00"));
      NotificationFixtures.placements(c, s, 9, AT);
      clock.pin(midnight.minusSeconds(60));
      assertEquals(0, round.run());
      assertEquals(11, mailbox.getTotalMessagesSent());

      clock.pin(midnight);
      NotificationFixtures.placements(c, s, 1, midnight.minusSeconds(1));
      assertEquals(0, round.run());
      assertEquals(11, mailbox.getTotalMessagesSent());

      NotificationFixtures.placements(c, s, 1, midnight);
      assertEquals(0, round.run());
      assertEquals(12, mailbox.getTotalMessagesSent());
    }
  }
}
