package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.sql.Connection;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;

/** Runs a migration in the middle of a request, which is how a release meets the one before it. */
final class BlockedMigration {
  private BlockedMigration() {}

  /**
   * Has the migration come before each statement of a request in turn: both finish, whichever of the
   * two waits. What the migration made is undone each time.
   *
   * @param ready puts back what the request needs, before each time it runs
   */
  static void beforeEveryStatement(
      DataSource source,
      ExecutorService pool,
      String name,
      Runnable ready,
      Runnable request,
      String sql)
      throws Exception {
    ready.run();
    request.run();
    ready.run();
    int statements = CountStatementHook.statementsOf(request);
    for (int nth = 1; nth <= statements; nth++) {
      ready.run();
      var running = new AtomicReference<Future<?>>();
      CountStatementHook.beforeStatement(nth, () -> running.set(begun(source, pool, sql)));
      request.run();
      assertFalse(CountStatementHook.disarm(), name + " has no statement " + nth);
      running.get().get(30, TimeUnit.SECONDS);
    }
  }

  /**
   * The migration in a transaction of its own, once it is through, waits for a lock, or sleeps before
   * it tries again to get its locks.
   */
  private static Future<?> begun(DataSource source, ExecutorService pool, String sql) {
    var backend = new CompletableFuture<Integer>();
    var running =
        pool.submit(
            () -> {
              try (Connection holder = source.getConnection()) {
                holder.setAutoCommit(false);
                backend.complete(
                    (Integer) TestSql.one(holder, "SELECT pg_backend_pid() AS pid").get("pid"));
                try {
                  TestSql.execute(holder, sql);
                } finally {
                  holder.rollback();
                }
              }
              return null;
            });
    try (Connection watcher = source.getConnection()) {
      int pid = backend.get(20, TimeUnit.SECONDS);
      while (!running.isDone()
          && !(Boolean)
              TestSql.one(
                      watcher,
                      "SELECT cardinality(pg_blocking_pids(pid)) > 0 OR coalesce(wait_event, '') ="
                          + " 'PgSleep' AS waits FROM pg_stat_activity WHERE pid = ?",
                      pid)
                  .get("waits")) Thread.sleep(5);
    } catch (Exception e) {
      throw new AssertionError(e);
    }
    return running;
  }
}
