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
      awaitBlockedBy(source, holderPid(holder));
      clock.pin(after);
      holder.commit();
      return response.get(30, TimeUnit.SECONDS);
    } finally {
      pool.shutdownNow();
    }
  }

  /** Work a test does on the holder's connection, inside its open transaction. */
  interface Held {
    void work(Connection holder) throws SQLException;
  }

  /**
   * Runs {@code work} in a transaction that stays open, starts the request, waits until PostgreSQL
   * shows the request blocked by that transaction, then commits it or rolls it back and returns
   * the response. It does not move the clock: the test pins it first. The request can be any other
   * work that has to wait, such as a migration.
   */
  static <T> T whileHeld(DataSource source, Held work, boolean commit, Supplier<T> request)
      throws Exception {
    return whileHeld(source, work, holder -> {}, commit, request);
  }

  /** The same, with more work in the holder's transaction once the request waits for it. */
  static <T> T whileHeld(
      DataSource source, Held work, Held onceItWaits, boolean commit, Supplier<T> request)
      throws Exception {
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try (Connection holder = source.getConnection()) {
      holder.setAutoCommit(false);
      work.work(holder);
      Future<T> response = pool.submit(request::get);
      awaitBlockedBy(source, holderPid(holder));
      onceItWaits.work(holder);
      if (commit) holder.commit();
      else holder.rollback();
      return response.get(30, TimeUnit.SECONDS);
    } finally {
      pool.shutdownNow();
    }
  }

  /** Lets go of what a holder holds: a commit of its open transaction. */
  interface Release {
    void letGo() throws SQLException;
  }

  /**
   * As {@link #whileHeld}, behind a transaction the test has open already, on a connection of its
   * own: starts the work, waits until that transaction blocks it, lets go and returns its result.
   */
  static <T> T whileHeldBy(
      DataSource source, Connection holder, Release release, Supplier<T> request)
      throws Exception {
    ExecutorService pool = Executors.newSingleThreadExecutor();
    try {
      Future<T> response = pool.submit(request::get);
      awaitBlockedBy(source, holderPid(holder));
      release.letGo();
      return response.get(30, TimeUnit.SECONDS);
    } finally {
      pool.shutdownNow();
    }
  }

  /**
   * As {@link #whileHeld}, for several requests at once: starts them all, waits until PostgreSQL
   * shows every one of them blocked by that transaction, then commits it or rolls it back and
   * returns the responses in the order of the requests.
   */
  static java.util.List<Response> whileHeldByAll(
      DataSource source, Held work, boolean commit, java.util.List<Supplier<Response>> requests)
      throws Exception {
    return whileHeldByAll(source, work, holder -> {}, commit, requests);
  }

  /** The same, with more work in the holder's transaction once every request waits for it. */
  static java.util.List<Response> whileHeldByAll(
      DataSource source,
      Held work,
      Held onceTheyWait,
      boolean commit,
      java.util.List<Supplier<Response>> requests)
      throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(requests.size());
    try (Connection holder = source.getConnection()) {
      holder.setAutoCommit(false);
      work.work(holder);
      java.util.List<Future<Response>> sent = new java.util.ArrayList<>();
      for (Supplier<Response> request : requests) sent.add(pool.submit(request::get));
      awaitBlockedBy(source, holderPid(holder), requests.size());
      onceTheyWait.work(holder);
      if (commit) holder.commit();
      else holder.rollback();
      java.util.List<Response> responses = new java.util.ArrayList<>();
      for (Future<Response> each : sent) responses.add(each.get(30, TimeUnit.SECONDS));
      return responses;
    } finally {
      pool.shutdownNow();
    }
  }

  /**
   * Runs {@code work} in a transaction that stays open and sends two requests: the first waits for
   * that transaction, and the second, sent once it does, for the first and not for the holder.
   * Then commits and returns both responses. {@link #whileHeldByAll} cannot tell this chain from
   * two that wait for the holder.
   */
  static java.util.List<Response> whileChained(
      DataSource source, Held work, Supplier<Response> first, Supplier<Response> second)
      throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try (Connection holder = source.getConnection()) {
      holder.setAutoCommit(false);
      work.work(holder);
      int held = holderPid(holder);
      Future<Response> one = pool.submit(first::get);
      long waiting = awaitWaiterOf(source, held, 0);
      Future<Response> two = pool.submit(second::get);
      awaitWaiterOf(source, waiting, held);
      holder.commit();
      return java.util.List.of(one.get(30, TimeUnit.SECONDS), two.get(30, TimeUnit.SECONDS));
    } finally {
      pool.shutdownNow();
    }
  }

  private static int holderPid(Connection holder) throws SQLException {
    return ((Number) TestSql.one(holder, "SELECT pg_backend_pid() AS pid").get("pid")).intValue();
  }

  /**
   * Waits until some backend is blocked by the holder. It asks on a connection of its own, in
   * autocommit: inside the holder's transaction PostgreSQL may keep showing the activity it first
   * saw. Counting only what the holder blocks ignores lock waits elsewhere in a shared database. A
   * request queued for the same row behind one that waits is blocked by that one, so the count
   * follows the queue back to the holder.
   */
  private static void awaitBlockedBy(DataSource source, int holderPid)
      throws SQLException, InterruptedException {
    awaitBlockedBy(source, holderPid, 1);
  }

  private static void awaitBlockedBy(DataSource source, int holderPid, int expected)
      throws SQLException, InterruptedException {
    await(
        source,
        expected,
        expected == 1
            ? "The request never waited for the lock"
            : "Fewer than " + expected + " requests waited for the lock",
        "WITH RECURSIVE blocked(pid) AS (SELECT pid FROM pg_stat_activity"
            + " WHERE ? = ANY(pg_blocking_pids(pid)) UNION SELECT a.pid FROM"
            + " pg_stat_activity a JOIN blocked b"
            + " ON b.pid = ANY(pg_blocking_pids(a.pid)))"
            + " SELECT count(*) AS n FROM blocked",
        holderPid);
  }

  /** The backend that waits for this one, once there is one that does not wait for the other. */
  private static long awaitWaiterOf(DataSource source, long pid, long other)
      throws SQLException, InterruptedException {
    return await(
        source,
        1,
        "No request waited for the lock of backend " + pid + " alone",
        "SELECT coalesce(min(pid), 0) AS n FROM pg_stat_activity"
            + " WHERE ? = ANY(pg_blocking_pids(pid)) AND NOT ? = ANY(pg_blocking_pids(pid))",
        (int) pid,
        (int) other);
  }

  /** Asks for {@code n} until it is at least this much, and returns it. */
  private static long await(
      DataSource source, long least, String otherwise, String sql, Object... args)
      throws SQLException, InterruptedException {
    Instant giveUp = Instant.now().plus(Duration.ofSeconds(20));
    try (Connection watcher = source.getConnection()) {
      watcher.setAutoCommit(true);
      while (Instant.now().isBefore(giveUp)) {
        long n = ((Number) TestSql.one(watcher, sql, args).get("n")).longValue();
        if (n >= least) return n;
        Thread.sleep(20);
      }
    }
    throw new AssertionError(otherwise);
  }
}
