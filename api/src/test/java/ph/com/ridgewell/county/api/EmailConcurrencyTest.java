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
}
