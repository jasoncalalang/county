package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.mailer.MockMailbox;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.persistence.EmailRound;

/** The rounds of two pods at once (plan PI19, B-C1 and T18). */
@QuarkusTest
class EmailConcurrencyTest {
  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;
  @Inject MockMailbox mailbox;
  @Inject EmailRound round;

  @BeforeEach
  void onTheShopsDay() throws SQLException {
    EmailFixtures.nothingLeft(source);
    clock.pin(AT);
  }

  @AfterEach
  void release() {
    CountStatementHook.disarm();
    clock.release();
  }

  /** Something happened in a business whose owner and one of whose staff want email. */
  private PaymentShop happened(Connection c) throws SQLException {
    var s = PaymentShop.make(c, "email-concurrent-" + UUID.randomUUID());
    EmailFixtures.owner(c, s, "owner-" + UUID.randomUUID() + "@example.test", AT);
    NotificationFixtures.wantsEmail(
        c,
        s.tenant(),
        EmailFixtures.staff(c, s, "staff-" + UUID.randomUUID() + "@example.test", AT),
        AT);
    NotificationFixtures.placements(c, s, 1, AT);
    mailbox.clear();
    return s;
  }

  /** A whole round on a thread of its own, as the timer of another pod runs it. */
  private void elsewhere() {
    try (var pod = Executors.newSingleThreadExecutor()) {
      assertEquals(0, pod.submit(round::run).get(20, TimeUnit.SECONDS));
    } catch (Exception e) {
      throw new IllegalStateException("The other round did not end well", e);
    }
  }

  /** What became of it when another round ran at one point of this one; null if all is well. */
  private String outcome(int statement) throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = happened(c);
      CountStatementHook.beforeStatement(statement, this::elsewhere);
      try {
        round.run();
      } catch (RuntimeException e) {
        return "the round threw " + e.getClass().getSimpleName();
      }
      assertTrue(!CountStatementHook.disarm(), "a round has no statement " + statement);
      var states =
          EmailFixtures.deliveries(c, s.tenant()).stream().map(row -> row.get("state")).toList();
      if (mailbox.getTotalMessagesSent() == 2 && states.equals(List.of("sent", "sent")))
        return null;
      return mailbox.getTotalMessagesSent() + " emails, " + states;
    }
  }

  @Test
  void oneEmailGoesToEachWhereverTheRoundsMeet() throws SQLException {
    int statements;
    try (Connection c = source.getConnection()) {
      happened(c);
      statements = CountStatementHook.statementsOf(round::run);
    }
    assertEquals(2, mailbox.getTotalMessagesSent());
    List<String> wrong = new ArrayList<>();
    for (int statement = 1; statement <= statements; statement++) {
      String outcome = outcome(statement);
      if (outcome != null) wrong.add("before statement " + statement + ": " + outcome);
      EmailFixtures.nothingLeft(source);
    }
    assertEquals(List.of(), wrong);
  }

  /**
   * A day in which three events wait that two members each want, with room for the emails of one; so
   * many emails were made before, and there may be at most so many after two rounds that met.
   */
  private record Day(List<Long> events, long made, long most) {}

  private interface Days {
    Day in(Connection c) throws SQLException;
  }

  /** The business made 98 of its 100, of another reseller's events. */
  private Day businessNearlyFull(Connection c) throws SQLException {
    var s = happened(c);
    EmailFixtures.nothingLeft(source);
    EmailFixtures.made(c, s.ben(), 98, AT);
    return new Day(NotificationFixtures.placements(c, s, 3, AT), 98, 102);
  }

  /** The reseller whose events wait made 48 of their 50, of one event, and the business no other. */
  private Day resellerNearlyFull(Connection c) throws SQLException {
    var s = happened(c);
    EmailFixtures.nothingLeft(source);
    EmailFixtures.madeOfOneEvent(c, s.rosa(), 48, AT);
    return new Day(NotificationFixtures.placements(c, s, 3, AT), 48, 52);
  }

  /** What was wrong with such a day when another round ran at one point of this one; or null. */
  private String overrun(Days days, int statement) throws SQLException {
    try (Connection c = source.getConnection()) {
      var day = days.in(c);
      CountStatementHook.beforeStatement(statement, this::elsewhere);
      try {
        assertEquals(0, round.run());
      } catch (RuntimeException e) {
        return "the round threw " + e.getClass().getSimpleName();
      }
      assertTrue(!CountStatementHook.disarm(), "a round has no statement " + statement);
      var made = EmailFixtures.emailsOf(c, day.events());
      long all = day.made() + made.stream().mapToLong(Long::longValue).sum();
      if (all <= day.most() && List.of(0L, 2L).containsAll(made)) return null;
      return all + " emails in the day, " + made + " of the three events";
    }
  }

  /** The same for every point of a round. */
  private List<String> overruns(Days days) throws SQLException {
    int statements;
    try (Connection c = source.getConnection()) {
      days.in(c);
      statements = CountStatementHook.statementsOf(round::run);
    }
    List<String> wrong = new ArrayList<>();
    for (int statement = 1; statement <= statements; statement++) {
      EmailFixtures.nothingLeft(source);
      String overrun = overrun(days, statement);
      if (overrun != null) wrong.add("before statement " + statement + ": " + overrun);
    }
    return wrong;
  }

  // Plan SF8, A5: no lock is taken for the ceiling, and this is all that costs.
  @Test
  void anotherRoundAddsAtMostTheEmailsOfOneEvent() throws SQLException {
    assertEquals(List.of(), overruns(this::businessNearlyFull));
  }

  // Plan SF8, A5 and rule 6: the same of a reseller's half.
  @Test
  void anotherRoundAddsAtMostTheEmailsOfOneEventToAResellersHalf() throws SQLException {
    assertEquals(List.of(), overruns(this::resellerNearlyFull));
  }
}
