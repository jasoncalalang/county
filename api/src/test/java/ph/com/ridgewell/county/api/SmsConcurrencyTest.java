package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ph.com.ridgewell.county.semaphore.FakeSemaphore.key;

import io.agroal.api.AgroalDataSource;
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
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.persistence.SmsConnections;
import ph.com.ridgewell.county.persistence.SmsRound;
import ph.com.ridgewell.county.semaphore.FakeSemaphore;

/** Two pods run their rounds at once, as they do while one replaces the other (PI19, C-O6, T19). */
@QuarkusTest
class SmsConcurrencyTest {
  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");

  FakeSemaphore semaphore;
  @Inject AgroalDataSource source;
  @Inject TestClock clock;
  @Inject SmsConnections connections;
  @Inject SmsRound round;

  @BeforeEach
  void onTheShopsDay() throws SQLException {
    SmsFixtures.nothingLeft(source);
    clock.pin(AT);
  }

  @AfterEach
  void release() {
    CountStatementHook.disarm();
    clock.release();
  }

  /** An order of a reseller who is texted was cancelled, and the text of it waits. */
  private PaymentShop happened(Connection c) throws SQLException {
    String owner = "sms-concurrent-" + UUID.randomUUID();
    var s = PaymentShop.make(c, owner);
    connections.connect(owner, new Secret(key('c')), null);
    TestSql.execute(c, "UPDATE reseller SET sms = true WHERE id = ?", s.rosa().id());
    SmsFixtures.waiting(c, s, s.rosa(), "cancelled", AT);
    semaphore.reset();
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
          SmsFixtures.messages(c, s.tenant()).stream().map(row -> row.get("state")).toList();
      if (semaphore.texts().size() == 1 && states.equals(List.of("sent"))) return null;
      return semaphore.texts().size() + " texts, " + states;
    }
  }

  @Test
  void oneTextGoesWhereverTheRoundsMeet() throws SQLException {
    int statements;
    try (Connection c = source.getConnection()) {
      happened(c);
      statements = CountStatementHook.statementsOf(round::run);
    }
    assertEquals(1, semaphore.texts().size());
    List<String> wrong = new ArrayList<>();
    for (int statement = 1; statement <= statements; statement++) {
      String outcome = outcome(statement);
      if (outcome != null) wrong.add("before statement " + statement + ": " + outcome);
      SmsFixtures.nothingLeft(source);
    }
    assertEquals(List.of(), wrong);
  }
}
