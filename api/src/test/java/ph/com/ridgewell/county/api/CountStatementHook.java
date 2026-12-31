package ph.com.ridgewell.county.api;

import io.quarkus.hibernate.orm.PersistenceUnitExtension;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.hibernate.resource.jdbc.spi.StatementInspector;

/**
 * A test seam in Hibernate's own hook for inspecting SQL, which production code does not know of.
 * It counts the statements that are prepared, so a test can say that a page asks no more of the
 * database for many rows than for one. Nothing else happens unless a test arms it. Armed, the next statement that counts invitations is
 * preceded by what the test hands over, run to completion on the same thread first, so a test can
 * make another transaction commit at one exact point between two statements of a request.
 */
@ApplicationScoped
@PersistenceUnitExtension
public class CountStatementHook implements StatementInspector {
  private static final AtomicReference<Runnable> BEFORE_INVITATION_COUNT = new AtomicReference<>();

  private static final AtomicInteger PREPARED = new AtomicInteger();

  /** How many statements are prepared while {@code work} runs. */
  static int statementsOf(Runnable work) {
    int before = PREPARED.get();
    work.run();
    return PREPARED.get() - before;
  }

  private record Turn(int statement, Runnable work) {}

  private static final AtomicReference<Turn> BEFORE_STATEMENT = new AtomicReference<>();

  /** Runs {@code work} once, just before the {@code nth} statement from now is prepared. */
  static void beforeStatement(int nth, Runnable work) {
    BEFORE_STATEMENT.set(new Turn(PREPARED.get() + nth, work));
  }

  /** Runs {@code work} once, just before the next statement that counts invitations is prepared. */
  static void beforeNextInvitationCount(Runnable work) {
    BEFORE_INVITATION_COUNT.set(work);
  }

  /** Whether the armed work has not run yet (and so is dropped). */
  static boolean disarm() {
    boolean waiting = BEFORE_STATEMENT.getAndSet(null) != null;
    return BEFORE_INVITATION_COUNT.getAndSet(null) != null || waiting;
  }

  @Override
  public String inspect(String sql) {
    int statement = PREPARED.incrementAndGet();
    Turn turn = BEFORE_STATEMENT.get();
    if (turn != null && turn.statement() == statement && BEFORE_STATEMENT.compareAndSet(turn, null))
      turn.work().run();
    if (sql.contains("count(") && sql.contains("staff_invitation")) {
      Runnable work = BEFORE_INVITATION_COUNT.getAndSet(null);
      if (work != null) work.run();
    }
    return sql;
  }
}
