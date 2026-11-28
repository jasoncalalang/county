package ph.com.ridgewell.county.api;

import io.restassured.response.Response;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import javax.sql.DataSource;
import ph.com.ridgewell.county.TestClock;

/**
 * Runs an HTTP request that has to wait for a row lock, and moves the pinned clock while it waits.
 * The request starts at {@code before}; once PostgreSQL shows it waiting, the clock moves to
 * {@code after} and the lock is released. A time read before the lock is {@code before}; a time
 * read after it is {@code after}.
 */
final class BlockedRequest {
  private BlockedRequest() {}

  static Response whileLocked(
      DataSource source,
      TestClock clock,
      String lockSql,
      Object lockArg,
      Instant before,
      Instant after,
      Supplier<Response> request)
      throws Exception {
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try (Connection holder = source.getConnection()) {
      holder.setAutoCommit(false);
      TestSql.rows(holder, lockSql, lockArg);
      clock.pin(before);
      Future<Response> response = pool.submit(request::get);
      awaitWaitingForALock(holder);
      clock.pin(after);
      holder.commit();
      return response.get(30, TimeUnit.SECONDS);
    } finally {
      pool.shutdownNow();
    }
  }

  private static void awaitWaitingForALock(Connection c) throws SQLException, InterruptedException {
    Instant giveUp = Instant.now().plus(Duration.ofSeconds(20));
    while (Instant.now().isBefore(giveUp)) {
      long waiting =
          ((Number)
                  TestSql.one(
                          c,
                          "SELECT count(*) AS n FROM pg_stat_activity"
                              + " WHERE wait_event_type = 'Lock' AND datname = current_database()")
                      .get("n"))
              .longValue();
      if (waiting > 0) return;
      Thread.sleep(20);
    }
    throw new AssertionError("The request never waited for the lock");
  }
}
