package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.persistence.Accounts;

/**
 * The migrations of notifications over a business of the release before, which goes on serving while
 * they run (plan PI19, A-M1, T25, and ADR 0009).
 */
@QuarkusTest
class NotificationMigrationTest {
  @Inject Accounts accounts;
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @BeforeEach
  void onTheShopsDay() {
    clock.pin(TestClock.manila(PaymentShop.TODAY + "T10:00:00"));
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  /** What the release before wrote, every column of it. */
  private static List<Object> written(Connection c) throws SQLException {
    List<Object> rows = new ArrayList<>();
    for (String table : List.of("sales_order", "order_event", "quote", "reseller"))
      rows.add(TestSql.rows(c, "SELECT to_jsonb(t)::text AS row FROM " + table + " t ORDER BY 1"));
    return rows;
  }

  /** As the release before places an order, confirms it, and has a quote accepted and declined. */
  private static void writtenByTheReleaseBefore(
      Connection c, PaymentShop s, long accepted, long declined) throws SQLException {
    long order =
        ListFixtures.order(
            c, s.tenant(), s.rosa().id(), s.ham(), 99, "placed",
            LocalDate.parse("2027-01-02"));
    assertEquals(
        1, TestSql.execute(c, "UPDATE sales_order SET status = 'confirmed' WHERE id = ?", order));
    assertEquals(
        1,
        TestSql.execute(
            c,
            "UPDATE quote SET status = 'accepted', accepted_at = now(), accepted_order_id = ?"
                + " WHERE id = ?",
            order,
            accepted));
    assertEquals(
        1,
        TestSql.execute(
            c,
            "UPDATE quote SET status = 'declined', declined_at = now() WHERE id = ?",
            declined));
  }

  private void onlyAdds(String migration) throws Exception {
    try (var scratch = MigrationScratch.before(source, migration)) {
      Connection c = scratch.connection();
      var s = PaymentShop.make(c, "notification-" + migration);
      long accepted = NotificationFixtures.sentQuote(c, s, s.rosa().id(), 1);
      long declined = NotificationFixtures.sentQuote(c, s, s.ben().id(), 2);
      var before = written(c);

      scratch.migrate();

      assertEquals(before, written(c));
      for (String table : List.of("notification", "notification_read"))
        assertEquals(List.of(), TestSql.rows(c, "SELECT * FROM " + table));
      writtenByTheReleaseBefore(c, s, accepted, declined);
    }
  }

  // ADR 0028, 2: nothing is made up for what happened before.
  @Test
  void theNotificationsAreAddedEmptyAndTheReleaseBeforeStillWrites() throws Exception {
    onlyAdds("notifications");
  }

  @Test
  void theirQuotesAreAddedAndTheReleaseBeforeStillWrites() throws Exception {
    onlyAdds("notification_quotes");
  }

  // B-M1
  @Test
  void theEmailsAreAddedEmptyAndTheReleaseBeforeStillTellsTheMembers() throws Exception {
    try (var scratch = MigrationScratch.before(source, "notification_emails")) {
      Connection c = scratch.connection();
      var s = PaymentShop.make(c, "notification-emails");
      NotificationFixtures.placements(c, s, 2, clock.instant());
      var before = NotificationFixtures.rows(c, s.tenant());

      scratch.migrate();

      assertEquals(before, NotificationFixtures.rows(c, s.tenant()));
      for (String table : List.of("notification_setting", "email_delivery"))
        assertEquals(List.of(), TestSql.rows(c, "SELECT * FROM " + table));
      NotificationFixtures.placements(c, s, 1, clock.instant());
      assertEquals(3, NotificationFixtures.rows(c, s.tenant()).size());
    }
  }

  /** What a pod does at any moment: what it needs first, and then the request itself. */
  private record Serving(BlockedRequest.Held before, Runnable request) {}

  private static Response post(String path, String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .post("/api/order/" + path);
  }

  private static String key() {
    return "\"idempotencyKey\":\"" + UUID.randomUUID() + "\"";
  }

  private Map<String, Serving> requests(Connection c, String owner) throws SQLException {
    var s = PaymentShop.make(c, owner);
    String rosa = s.rosa().token();
    long quote = NotificationFixtures.sentQuote(c, s, s.rosa().id(), 1);
    BlockedRequest.Held sentAgain =
        other ->
            TestSql.execute(
                other,
                "UPDATE quote SET status = 'sent', accepted_order_id = NULL WHERE id = ?",
                quote);
    Map<String, Serving> requests = new LinkedHashMap<>();
    requests.put(
        "a placement",
        new Serving(
            other -> {},
            () ->
                post(
                        rosa + "/orders",
                        "{\"lines\":[{"
                            + CatalogFixtures.baseOf(s.ham())
                            + ",\"quantity\":1}],"
                            + key()
                            + "}")
                    .then()
                    .statusCode(201)));
    requests.put(
        "an acceptance",
        new Serving(
            sentAgain,
            () ->
                post(rosa + "/quotes/" + quote + "/accept", "{" + key() + "}")
                    .then()
                    .statusCode(201)));
    requests.put(
        "a decline",
        new Serving(
            sentAgain,
            () -> post(rosa + "/quotes/" + quote + "/decline", "{}").then().statusCode(200)));
    requests.put(
        "a confirm",
        new Serving(
            other ->
                TestSql.execute(
                    other, "UPDATE sales_order SET status = 'placed' WHERE id = ?",
                    s.rosa().placed()),
            () -> PaymentApi.confirm(s.rosa().placed()).then().statusCode(200)));
    requests.put(
        "a first sign-in",
        new Serving(
            other -> {},
            () ->
                accounts.create(
                    "notification-" + UUID.randomUUID(),
                    new Requests.Settings("Nena's", "16:00", Set.of(1, 2, 3)))));
    return requests;
  }

  /** The files, and which requests write the one busy table a file locks and so wait for it. */
  private static final Map<String, Set<String>> WAIT = waits();

  private static Map<String, Set<String>> waits() {
    Map<String, Set<String>> waits = new LinkedHashMap<>();
    waits.put("V34__notifications.sql", Set.of("a placement", "an acceptance", "a confirm"));
    waits.put("V35__notification_quotes.sql", Set.of("an acceptance", "a decline"));
    waits.put(
        "V36__notification_emails.sql", Set.of("a placement", "an acceptance", "a decline"));
    return waits;
  }

  /**
   * The file, for tables of other names: its own are there already, and a pod of the release before
   * never asks for them, as one of this release does. The notifications are V36's only by name.
   */
  private static String again(String file) throws IOException {
    Path path = Path.of("src/main/resources/db/migration").resolve(file);
    assertTrue(Files.exists(path), "there is no " + file);
    String text = Files.readString(path);
    if (file.startsWith("V36"))
      return text.replaceAll("\\b(notification_setting|email_delivery)", "again_$1");
    String sql = text.replaceAll("\\bnotification", "again_notification");
    return sql.contains("CREATE TABLE again_notification")
        ? sql
        : "CREATE TABLE again_notification (LIKE notification);\n" + sql;
  }

  // Both take the locks of the files themselves, and undo what they made.
  @Test
  @TestSecurity(
      user = "notification-locks",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "notification-locks")})
  void whatIsBegunWhileAMigrationRunsWaitsForItAndThenSucceeds() throws Exception {
    try (Connection other = source.getConnection()) {
      var requests = requests(other, "notification-locks");
      for (var file : WAIT.entrySet()) {
        String sql = again(file.getKey());
        for (var request : requests.entrySet()) {
          request.getValue().before().work(other);
          if (file.getValue().contains(request.getKey()))
            BlockedRequest.whileHeld(
                source,
                holder -> TestSql.execute(holder, sql),
                false,
                () -> {
                  request.getValue().request().run();
                  return true;
                });
          else
            try (Connection holder = source.getConnection()) {
              holder.setAutoCommit(false);
              TestSql.execute(holder, sql);
              request.getValue().request().run();
              holder.rollback();
            }
        }
      }
    }
  }

  // The migration comes before each statement of the request in turn.
  @Test
  @TestSecurity(
      user = "notification-locks-before",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "notification-locks-before")})
  void whatIsBegunBeforeAMigrationFinishesAndSoDoesTheMigration() throws Exception {
    var pool = Executors.newSingleThreadExecutor();
    try (Connection other = source.getConnection()) {
      var requests = requests(other, "notification-locks-before");
      for (String file : WAIT.keySet())
        for (var request : requests.entrySet())
          everyStatement(pool, other, request.getKey(), request.getValue(), again(file));
    } finally {
      CountStatementHook.disarm();
      pool.shutdownNow();
    }
  }

  private void everyStatement(
      ExecutorService pool, Connection other, String name, Serving serving, String sql)
      throws Exception {
    serving.before().work(other);
    serving.request().run();
    serving.before().work(other);
    int statements = CountStatementHook.statementsOf(serving.request());
    for (int nth = 1; nth <= statements; nth++) {
      serving.before().work(other);
      var running = new AtomicReference<Future<?>>();
      CountStatementHook.beforeStatement(nth, () -> running.set(begun(pool, sql)));
      serving.request().run();
      assertFalse(CountStatementHook.disarm(), name + " has no statement " + nth);
      running.get().get(30, TimeUnit.SECONDS);
    }
  }

  /** The migration in a transaction of its own, once it is through or waits for a lock. */
  private Future<?> begun(ExecutorService pool, String sql) {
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
              TestSql.one(watcher, "SELECT cardinality(pg_blocking_pids(?)) > 0 AS waits", pid)
                  .get("waits")) Thread.sleep(5);
    } catch (Exception e) {
      throw new AssertionError(e);
    }
    return running;
  }
}
