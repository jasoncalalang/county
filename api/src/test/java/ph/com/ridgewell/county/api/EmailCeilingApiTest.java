package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.hasItems;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.mailer.MockMailbox;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.persistence.EmailRound;

/** How much email one business can make in a day (plan SF8). */
@QuarkusTest
class EmailCeilingApiTest {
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

  /** A business whose owner wants email. */
  private static PaymentShop shop(Connection c, String subject) throws SQLException {
    var s = PaymentShop.make(c, subject);
    EmailFixtures.owner(c, s, someone(), AT);
    return s;
  }

  private static PaymentShop shop(Connection c) throws SQLException {
    return shop(c, "email-ceiling-" + UUID.randomUUID());
  }

  /** An address that no other test has. */
  private static String someone() {
    return "member-" + UUID.randomUUID() + "@example.test";
  }

  // A1, A6
  @Test
  @TestSecurity(
      user = "email-ceiling-owner",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "email-ceiling-owner")})
  void theHundredAndFirstEmailOfADayIsNotMade() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c, "email-ceiling-owner");
      EmailFixtures.made(c, s.ben(), 99, AT);
      var events = NotificationFixtures.placements(c, s, 2, AT);

      assertEquals(0, round.run());

      assertEquals(1, mailbox.getTotalMessagesSent());
      assertEquals(List.of(1L, 0L), EmailFixtures.emailsOf(c, events));
      assertEquals(0, EmailFixtures.waiting(c, s.tenant()));
      NotificationApi.list("")
          .then()
          .statusCode(200)
          .body(
              "items.id",
              hasItems(events.stream().map(Long::intValue).toArray(Integer[]::new)));
    }
  }

  // A1
  @Test
  void anEventGoesToEveryoneWhoWantsItOrToNobody() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long staff = EmailFixtures.staff(c, s, someone(), AT);
      NotificationFixtures.wantsEmail(c, s.tenant(), staff, AT);
      EmailFixtures.made(c, s.ben(), 99, AT);
      var events = NotificationFixtures.placements(c, s, 1, AT);

      assertEquals(0, round.run());

      assertEquals(0, mailbox.getTotalMessagesSent());
      assertEquals(List.of(0L), EmailFixtures.emailsOf(c, events));
      assertEquals(0, EmailFixtures.waiting(c, s.tenant()));

      // Each event is judged alone: a later one that fewer want still fits.
      TestSql.execute(c, "UPDATE notification_setting SET email = false WHERE user_id = ?", staff);
      NotificationFixtures.placements(c, s, 1, AT);

      assertEquals(0, round.run());

      assertEquals(1, mailbox.getTotalMessagesSent());
      assertEquals(List.of(0L), EmailFixtures.emailsOf(c, events));
    }
  }

  // A4
  @Test
  void anEmailCountsOnceWhateverBecameOfIt() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      EmailFixtures.made(c, s.ben(), 25, AT);
      EmailFixtures.made(c, s.ben(), 25, AT, "'skipped', 0, at, at");
      EmailFixtures.made(c, s.ben(), 25, AT, "'sending', 0, at, null");
      EmailFixtures.made(c, s.ben(), 25, AT, "'pending', 3, at, null");
      var events = NotificationFixtures.placements(c, s, 1, AT);

      assertEquals(0, round.run());

      assertEquals(0, mailbox.getTotalMessagesSent());
      assertEquals(List.of(0L), EmailFixtures.emailsOf(c, events));
    }
  }

  // A7: the day is the event's own, not the one in which it is seen to.
  @Test
  void theDayIsManilasAndTheNextOneBeginsAgain() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      var midnight =
          TestClock.manila(LocalDate.parse(PaymentShop.TODAY).plusDays(1) + "T00:00:00");
      var last = midnight.minusSeconds(1);
      EmailFixtures.made(c, s.ben(), 50, TestClock.manila(PaymentShop.TODAY + "T00:00:00"));
      EmailFixtures.made(c, s.ben(), 49, last);
      clock.pin(midnight);
      // The first email of the new day takes nothing from the day before.
      var first = NotificationFixtures.placements(c, s, 1, midnight);
      assertEquals(0, round.run());
      assertEquals(List.of(1L), EmailFixtures.emailsOf(c, first));

      var late = NotificationFixtures.placements(c, s, 2, last);
      assertEquals(0, round.run());
      assertEquals(List.of(1L, 0L), EmailFixtures.emailsOf(c, late));

      var next = NotificationFixtures.placements(c, s, 1, midnight);
      assertEquals(0, round.run());
      assertEquals(List.of(1L), EmailFixtures.emailsOf(c, next));
      assertEquals(3, mailbox.getTotalMessagesSent());
    }
  }

  // A3
  @Test
  void aBusinessAtItsCeilingLeavesAnothersEmailGoing() throws SQLException {
    try (Connection c = source.getConnection()) {
      var full = shop(c);
      EmailFixtures.made(c, full.ben(), 100, AT);
      var refused = NotificationFixtures.placements(c, full, 1, AT);
      var other = shop(c);
      var events = NotificationFixtures.placements(c, other, 1, AT);

      assertEquals(0, round.run());

      assertEquals(1, mailbox.getTotalMessagesSent());
      assertEquals(List.of(0L), EmailFixtures.emailsOf(c, refused));
      assertEquals(List.of(1L), EmailFixtures.emailsOf(c, events));
    }
  }

  // A2: the ten events of a link that ten members want would be the whole day.
  @Test
  void oneLinkCannotUseUpTheDayOfItsBusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      for (int i = 0; i < 9; i++)
        NotificationFixtures.wantsEmail(
            c, s.tenant(), EmailFixtures.staff(c, s, someone(), AT), AT);
      for (int i = 0; i < 6; i++) {
        long order = NotificationApi.placed(s.rosa().token(), s.ham());
        NotificationApi.cancel(s.rosa().token(), order).then().statusCode(200);
      }
      long other = NotificationApi.placed(s.ben().token(), s.ham());

      // Each sends 20.
      for (int i = 0; i < 6; i++) assertEquals(0, round.run());

      var events = NotificationFixtures.rows(c, s.tenant());
      assertEquals(other, events.getLast().get("order_id"));
      assertEquals(
          List.of(10L, 10L, 10L, 10L, 10L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 10L),
          EmailFixtures.emailsOf(c, events.stream().map(TestSql::id).toList()));
      assertEquals(60, mailbox.getTotalMessagesSent());
    }
  }
}
