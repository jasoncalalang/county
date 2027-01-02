package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.CapturedLog;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.domain.NotificationLetters.Letter;
import ph.com.ridgewell.county.domain.NotificationRules;
import ph.com.ridgewell.county.mail.FakeSmtp;
import ph.com.ridgewell.county.mail.MailFailure;
import ph.com.ridgewell.county.mail.Mailbox;
import ph.com.ridgewell.county.persistence.DispatchTimer;
import ph.com.ridgewell.county.persistence.EmailRound;

/** A mail server that does not take an email (plan PI19, B-R1, T20, T24 and T26). */
@QuarkusTest
@TestProfile(EmailFailureApiTest.NoMock.class)
class EmailFailureApiTest {
  /** The mailer itself, and a server of ours for it to talk to. */
  public static class NoMock implements QuarkusTestProfile {
    @Override
    public List<TestResourceEntry> testResources() {
      return List.of(new TestResourceEntry(FakeSmtp.class));
    }
  }

  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");

  /** What an email may take and the rest of a round with it. */
  private static final Duration LONGEST = NotificationRules.MAIL_DEADLINE.plusSeconds(5);

  FakeSmtp server;
  @Inject AgroalDataSource source;
  @Inject TestClock clock;
  @Inject EmailRound round;
  @Inject Mailbox mailbox;
  @Inject DispatchTimer timer;

  @BeforeEach
  void onTheShopsDay() throws SQLException {
    EmailFixtures.nothingLeft(source);
    clock.pin(AT);
  }

  @AfterEach
  void release() {
    server.down();
    clock.release();
  }

  private static PaymentShop shop(Connection c) throws SQLException {
    var s = PaymentShop.make(c, "email-failure-" + UUID.randomUUID());
    EmailFixtures.owner(c, s, "owner-" + UUID.randomUUID() + "@example.test", AT);
    return s;
  }

  /** One round, and how many emails of it did not go. */
  private int failed() {
    return assertDoesNotThrow(round::run);
  }

  /** The one email of a shop: its state, how often it was tried, when it is due and if it is done. */
  private static List<Object> email(Connection c, PaymentShop s) throws SQLException {
    var rows = EmailFixtures.deliveries(c, s.tenant());
    assertEquals(1, rows.size());
    var row = rows.getFirst();
    return List.of(
        row.get("state"),
        row.get("tries"),
        ((Timestamp) row.get("not_before")).toInstant(),
        row.get("closed_at") != null);
  }

  @Test
  void anEmailThatDoesNotGoIsTriedAgainLaterEachTimeAndForADay() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      NotificationFixtures.placements(c, s, 1, AT);
      var due = AT;
      int tries = 0;
      for (int minutes : new int[] {1, 5, 25, 120, 120}) {
        clock.pin(due);
        assertEquals(1, failed());
        due = due.plus(Duration.ofMinutes(minutes));
        assertEquals(List.of("pending", ++tries, due, false), email(c, s));
        clock.pin(due.minusSeconds(1));
        assertEquals(0, failed());
        assertEquals(List.of("pending", tries, due, false), email(c, s));
      }

      clock.pin(AT.plus(Duration.ofHours(24)));
      assertEquals(1, failed());
      var last = AT.plus(Duration.ofHours(26));
      assertEquals(List.of("pending", ++tries, last, false), email(c, s));

      clock.pin(last);
      assertEquals(0, failed());
      assertEquals(List.of("skipped", tries, last, true), email(c, s));
    }
  }

  // One that does not go holds up none of the others.
  @Test
  void theRestOfTheRoundIsTriedToo() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      NotificationFixtures.placements(c, s, 3, AT);

      assertEquals(3, failed());

      for (var row : EmailFixtures.deliveries(c, s.tenant()))
        assertEquals(List.of("pending", 1), List.of(row.get("state"), row.get("tries")));
    }
  }

  // T24: a server without TLS is told neither the password nor the address.
  @Test
  void nothingIsToldToAServerWithoutTls() throws SQLException {
    server.withoutTls();
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      NotificationFixtures.placements(c, s, 1, AT);

      assertEquals(1, failed());

      assertEquals(List.of("pending", 1, AT.plusSeconds(60), false), email(c, s));
      var told = server.told();
      assertTrue(told.getFirst().startsWith("EHLO"), "told: " + told.getFirst());
      for (String line : told.subList(1, told.size()))
        assertTrue(line.equals("QUIT"), "told: " + line);
    }
  }

  // T24: what the cases below are held against. The login goes over TLS only.
  @Test
  void anEmailIsTakenOverTlsAndTheLoginIsToldOnlyThen() throws SQLException {
    server.takes();
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      NotificationFixtures.placements(c, s, 1, AT);

      assertEquals(0, failed());

      assertEquals(List.of("sent", 0, AT, true), email(c, s));
      assertEquals(
          List.of("EHLO", "STARTTLS", "EHLO", "AUTH", "MAIL", "RCPT", "DATA"),
          server.told().stream().limit(7).map(line -> line.split("[ :]")[0]).toList());
      var taken = server.taken();
      assertEquals(1, taken.size());
      assertTrue(taken.getFirst().to().startsWith("owner-"), taken.getFirst().to());
      assertTrue(taken.getFirst().lines().contains("From: county@example.test"));
    }
  }

  @Test
  void nothingIsToldToAServerWithTheCertificateOfAnotherHost() throws SQLException {
    server.ofAnotherHost();
    nothingIsToldBeforeTls();
  }

  @Test
  void nothingIsToldToAServerWhoseCertificateNobodyTrustedGave() throws SQLException {
    server.ofNobodyTrusted();
    nothingIsToldBeforeTls();
  }

  /** Neither the first time nor the second, when the mailer has been used already. */
  private void nothingIsToldBeforeTls() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      NotificationFixtures.placements(c, s, 1, AT);

      assertEquals(1, failed());
      clock.pin(AT.plusSeconds(60));
      assertEquals(1, failed());

      assertEquals("pending", email(c, s).getFirst());
      var told = server.told();
      assertEquals(4, told.size(), "told: " + told);
      for (int i = 0; i < told.size(); i++)
        assertTrue(told.get(i).startsWith(i % 2 == 0 ? "EHLO" : "STARTTLS"), "told: " + told);
    }
  }

  // T20
  @Test
  void aServerThatSaysNothingIsGivenUp() throws SQLException {
    server.silent();
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      NotificationFixtures.placements(c, s, 1, AT);
      long began = System.nanoTime();

      assertEquals(1, failed());

      var took = Duration.ofNanos(System.nanoTime() - began);
      assertTrue(took.compareTo(LONGEST) < 0, "took " + took);
      assertEquals(List.of("pending", 1, AT.plusSeconds(60), false), email(c, s));
    }
  }

  // T20: what is given up is over, and keeps no connection. The mailer's pool has ten.
  @Test
  void manySendsGivenUpLeaveAWayForTheNextOne() throws Exception {
    int more = 11;
    server.silent();
    try (var at = Executors.newFixedThreadPool(more)) {
      Callable<Boolean> send = () -> sent("silent@example.test");
      for (var each : at.invokeAll(Collections.nCopies(more, send))) assertFalse(each.get());
    }
    server.takes();

    assertTrue(sent("next@example.test"), "the next email did not go either");

    assertEquals(
        List.of("next@example.test"), server.taken().stream().map(FakeSmtp.Taken::to).toList());
    server.settle();
    assertEquals(0, server.connected());
  }

  private boolean sent(String to) {
    try {
      mailbox.send(to, new Letter("New order 12", "A reseller placed order 12"));
      return true;
    } catch (MailFailure e) {
      return false;
    }
  }

  // T6: a round hands over no such address (EmailRoundApiTest), and the mailbox takes none either.
  @Test
  void anAddressWithALineBreakIsToldToNobody() {
    server.takes();

    assertFalse(sent("one@example.test\r\nRCPT TO:<two@example.test"));

    assertEquals(List.of(), server.told());
  }

  // T9, T20: a server that answers within the deadline each time and is over it in all. Who was
  // removed or turned email off meanwhile gets nothing of what was given up before.
  @Test
  void whatWasGivenUpIsNotDeliveredAfterAll() throws Exception {
    String staff = "staff-" + UUID.randomUUID() + "@example.test";
    server.slow(Duration.ofSeconds(6));
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long member = EmailFixtures.staff(c, s, staff, AT);
      NotificationFixtures.wantsEmail(c, s.tenant(), member, AT);
      NotificationFixtures.placements(c, s, 1, AT);
      assertEquals(2, failed());

      EmailFixtures.removed(c, member);
      TestSql.execute(
          c, "UPDATE notification_setting SET email = false WHERE tenant_id = ?", s.tenant());
      server.hurry();
      server.settle();

      assertEquals(List.of(), server.taken().stream().map(FakeSmtp.Taken::to).toList());
      assertEquals(0, server.connected());
      clock.pin(AT.plusSeconds(60));
      assertEquals(0, failed());
      for (var row : EmailFixtures.deliveries(c, s.tenant()))
        assertEquals(List.of("skipped", 1), List.of(row.get("state"), row.get("tries")));
      assertEquals(List.of(), server.taken());
    }
  }

  // B-G1, T8: whoever runs the deployment reads how many, and no log says who.
  @Test
  void aRoundOverAServerThatDoesNotTakeItWritesOneLineWithACount() throws SQLException {
    String staff = "staff-" + UUID.randomUUID() + "@example.test";
    try (Connection c = source.getConnection();
        var log = CapturedLog.ofEverything()) {
      var s = shop(c);
      NotificationFixtures.wantsEmail(
          c, s.tenant(), EmailFixtures.staff(c, s, staff, AT), AT);
      NotificationFixtures.placements(c, s, 1, AT);

      timer.mail();
      clock.pin(AT.plusSeconds(60));
      server.withoutTls();
      timer.mail();

      String line = "WARN Notifications by EMAIL: 2 were not sent in this round";
      assertEquals(
          List.of(line, line),
          log.lines().stream().filter(text -> text.contains("Notifications by")).toList());
      assertEquals(List.of(), log.lines().stream().filter(EmailFailureApiTest::names).toList());
      // A round with nothing to say says nothing.
      timer.mail();
      assertEquals(
          2, log.lines().stream().filter(text -> text.contains("Notifications by")).count());
    }
  }

  /** Whether a text has an address of the test's, the reseller's name or the login. */
  private static boolean names(String text) {
    return List.of("example.test", "Rosa", "password").stream().anyMatch(text::contains);
  }

  // T8
  @Test
  void theFailureSaysNothingOfTheEmail() {
    var failure =
        assertThrows(
            MailFailure.class,
            () -> mailbox.send("rosa@example.test", new Letter("New order 12", "A reseller")));
    assertEquals("The mail server did not take an email", failure.getMessage());
    assertNull(failure.getCause());
    assertEquals(0, failure.getSuppressed().length);
    assertFalse(failure.toString().contains("rosa"));
  }
}
