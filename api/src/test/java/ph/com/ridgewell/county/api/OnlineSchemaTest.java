package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ph.com.ridgewell.county.api.OnlineFixtures.CONNECTION;
import static ph.com.ridgewell.county.api.OnlineFixtures.SESSION;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.api.BlockedRequest.Held;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.persistence.Accounts;

/**
 * Online payments as stored (plan PI17, A-M2, B-M2 and B-M3): what the database refuses whoever
 * asks, and who waits while the two migrations run.
 */
@QuarkusTest
class OnlineSchemaTest {
  private static final String SEALED = "v1.none.none";
  private static final String ENDED = "2027-01-02T00:00:00Z";

  @Inject Accounts accounts;
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private static void refused(Connection c, String rule, String sql, Object... args) {
    var refusal = assertThrows(SQLException.class, () -> TestSql.execute(c, sql, args), sql);
    assertTrue(refusal.getMessage().contains(rule), "refused by another rule: " + refusal);
  }

  private static long business(Connection c) throws SQLException {
    TestSql.requireTable(c, "payment_connection");
    return TestOwners.createBusiness(c, "online-schema-" + UUID.randomUUID());
  }

  private static String hook() {
    return UUID.randomUUID().toString().replace("-", "").substring(0, 22);
  }

  private static void stored(Connection c, Object... args) throws SQLException {
    assertEquals(1, TestSql.execute(c, CONNECTION, args));
  }

  @Test
  void aBusinessHasOneConnectionThatIsNotEndedAndAnyNumberThatAre() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = business(c);
      stored(c, tenant, hook(), SEALED, null);
      refused(c, "payment_connection_current", CONNECTION, tenant, hook(), SEALED, null);
      stored(c, tenant, hook(), null, ENDED);
      stored(c, tenant, hook(), null, ENDED);
      stored(c, business(c), hook(), SEALED, null);
    }
  }

  // T24
  @Test
  void anEndedConnectionHasNoKeyAndOneNotEndedHasOne() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = business(c);
      refused(c, "payment_connection_key_check", CONNECTION, tenant, hook(), SEALED, ENDED);
      refused(c, "payment_connection_key_check", CONNECTION, tenant, hook(), null, null);
      stored(c, tenant, hook(), SEALED, null);
      refused(
          c, "payment_connection_key_check",
          "UPDATE payment_connection SET ended_at = now() WHERE tenant_id = ?", tenant);
      assertEquals(
          1,
          TestSql.execute(
              c,
              "UPDATE payment_connection SET ended_at = now(), key_sealed = NULL WHERE"
                  + " tenant_id = ?",
              tenant));
    }
  }

  // T4: the hook alone says whose event it is.
  @Test
  void aHookIsOfOneConnectionOfAllBusinessesAlsoOfAnEndedOne() throws SQLException {
    try (Connection c = source.getConnection()) {
      String hook = hook();
      stored(c, business(c), hook, null, ENDED);
      refused(c, "payment_connection_hook_unique", CONNECTION, business(c), hook, SEALED, null);
    }
  }

  @Test
  void aConnectionIsOfABusinessThatExists() throws SQLException {
    try (Connection c = source.getConnection()) {
      business(c);
      refused(
          c, "payment_connection_tenant_id_fkey",
          CONNECTION, Long.MAX_VALUE, hook(), SEALED, null);
    }
  }

  /** A shop, and its connection that is not ended. */
  private record Connected(PaymentShop shop, long connection) {
    /** A session for an order of Rosa's, for what it comes to. */
    Object[] session(long order, String state, String providerId, Long payment) {
      return session(shop.rosa().id(), order, connection, state, providerId, payment);
    }

    Object[] session(
        long reseller, long order, long of, String state, String providerId, Long payment) {
      return new Object[] {
        shop.tenant(), reseller, order, of, UUID.randomUUID(), "1000", state, providerId, payment
      };
    }

    /** The same session with this in the place of one value. */
    static Object[] with(Object[] session, int place, Object value) {
      var changed = session.clone();
      changed[place] = value;
      return changed;
    }
  }

  private static Connected connected(Connection c) throws SQLException {
    TestSql.requireTable(c, "payment_session");
    var shop = PaymentShop.make(c, "online-schema-" + UUID.randomUUID());
    return new Connected(shop, connection(c, shop.tenant(), SEALED, null));
  }

  private static long connection(Connection c, long tenant, String key, String ended)
      throws SQLException {
    return TestSql.id(
        TestSql.one(c, CONNECTION + " RETURNING id", tenant, hook(), key, ended));
  }

  // T15
  @Test
  void anOrderHasOneSessionThatIsBeingMadeOrIsOpenAndAnyNumberThatAreOver() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = connected(c);
      long order = s.shop().rosa().thousand();
      for (String over : List.of("paid", "expired", "abandoned", "expired"))
        TestSql.execute(c, SESSION, s.session(order, over, null, null));
      for (String live : List.of("creating", "open")) {
        TestSql.execute(c, SESSION, s.session(order, live, null, null));
        for (String other : List.of("creating", "open"))
          refused(c, "payment_session_live", SESSION, s.session(order, other, null, null));
        TestSql.execute(
            c, "UPDATE payment_session SET state = 'expired' WHERE order_id = ?", order);
      }
      TestSql.execute(c, SESSION, s.session(s.shop().rosa().placed(), "open", null, null));
    }
  }

  // T2, T5
  @Test
  void aSessionIsOfAnOrderAConnectionAndAPaymentOfItsOwnBusinessAndReseller()
      throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = connected(c);
      var b = connected(c);
      var rosa = s.shop().rosa();
      refused(
          c, "payment_session_tenant_id_reseller_id_order_id_fkey",
          SESSION, s.session(s.shop().ben().thousand(), "open", null, null));
      refused(
          c, "payment_session_tenant_id_reseller_id_order_id_fkey",
          SESSION, s.session(b.shop().rosa().thousand(), "open", null, null));
      refused(
          c, "payment_session_tenant_id_connection_id_fkey",
          SESSION, s.session(rosa.id(), rosa.thousand(), b.connection(), "open", null, null));
      for (long payment :
          new long[] {
            PaymentFixtures.payment(c, b.shop().tenant(), b.shop().rosa().id(), "1", "2026-12-31"),
            PaymentFixtures.payment(c, s.shop().tenant(), s.shop().ben().id(), "1", "2026-12-31")
          })
        refused(
            c, "payment_session_tenant_id_reseller_id_payment_id_fkey",
            SESSION, s.session(rosa.thousand(), "paid", null, payment));
      long own = PaymentFixtures.payment(c, s.shop().tenant(), rosa.id(), "1", "2026-12-31");
      TestSql.execute(c, SESSION, s.session(rosa.thousand(), "paid", null, own));
    }
  }

  // T6, T16
  @Test
  void aPaymentAnIdOfPayMongosAndAKeyAreEachOfOneSession() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = connected(c);
      var rosa = s.shop().rosa();
      long payment = PaymentFixtures.payment(c, s.shop().tenant(), rosa.id(), "1", "2026-12-31");
      var first = s.session(rosa.thousand(), "paid", "cs_schema", payment);
      TestSql.execute(c, SESSION, first);
      refused(
          c, "payment_session_payment_unique",
          SESSION, s.session(rosa.fiveHundred(), "paid", "cs_other", payment));
      refused(
          c, "payment_session_provider_id_unique",
          SESSION, s.session(rosa.fiveHundred(), "expired", "cs_schema", null));
      refused(
          c, "payment_session_request_key_unique",
          SESSION,
          Connected.with(
              s.session(rosa.fiveHundred(), "expired", "cs_other", null), 4, first[4]));
      long before = connection(c, s.shop().tenant(), null, ENDED);
      TestSql.execute(
          c,
          SESSION,
          s.session(rosa.id(), rosa.fiveHundred(), before, "expired", "cs_schema", null));
    }
  }

  // Opening an order reads its newest session in any state; most orders have none.
  @Test
  void theSessionsOfAnOrderHaveAnIndexInEveryState() throws SQLException {
    try (Connection c = source.getConnection()) {
      var definitions =
          TestSql.rows(
                  c,
                  "SELECT indexdef AS definition FROM pg_indexes WHERE schemaname ="
                      + " current_schema() AND tablename = 'payment_session'")
              .stream()
              .map(row -> (String) row.get("definition"))
              .toList();
      assertTrue(
          definitions.stream().anyMatch(d -> d.endsWith("(tenant_id, order_id)")),
          definitions.toString());
    }
  }

  @Test
  void aSessionIsForAPesoOrMoreAndInAStateCountyKnows() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = connected(c);
      var session = s.session(s.shop().rosa().thousand(), "expired", null, null);
      refused(c, "payment_session_amount_check", SESSION, Connected.with(session, 5, "0.99"));
      refused(c, "payment_session_state_check", SESSION, Connected.with(session, 6, "done"));
      refused(c, "payment_session_state_check", SESSION, Connected.with(session, 6, "OPEN"));
      TestSql.execute(c, SESSION, Connected.with(session, 5, "1.00"));
    }
  }

  /** What a pod of the release before does at any moment, each able to be done again and again. */
  private Map<String, Held> requests(Connection c, String owner) throws SQLException {
    var s = PaymentShop.make(c, owner);
    Map<String, Held> requests = new LinkedHashMap<>();
    requests.put(
        "a placement",
        other ->
            given()
                .basePath("")
                .contentType("application/json")
                .body(
                    "{\"lines\":[{"
                        + CatalogFixtures.baseOf(s.ham())
                        + ",\"quantity\":1}],\"note\":\"\",\"idempotencyKey\":\""
                        + UUID.randomUUID()
                        + "\"}")
                .post("/api/order/" + s.rosa().token() + "/orders")
                .then()
                .statusCode(201));
    requests.put(
        "a confirm",
        other -> {
          TestSql.execute(
              other, "UPDATE sales_order SET status = 'placed' WHERE id = ?", s.rosa().placed());
          PaymentApi.confirm(s.rosa().placed()).then().statusCode(200);
        });
    requests.put(
        "a payment",
        other -> PaymentApi.recorded(s.rosa().id(), "1", PaymentApi.line(s.rosa().thousand(), "1")));
    requests.put(
        "a first sign-in",
        other ->
            accounts.create(
                "online-schema-" + UUID.randomUUID(),
                new Requests.Settings("Nena's", "16:00", Set.of(1, 2, 3))));
    return requests;
  }

  /** Which of them write a table the file locks, and so wait for it. */
  private static final Map<String, Set<String>> WAIT =
      Map.of(
          "V32__online_payment_connections.sql", Set.of("a placement", "a first sign-in"),
          "V33__online_payment_sessions.sql", Set.of("a placement", "a confirm", "a payment"));

  /** The file, for a table of another name: the one it makes is there already. */
  private static String again(String file) throws IOException {
    String sql = Files.readString(Path.of("src/main/resources/db/migration").resolve(file));
    var made = Pattern.compile("CREATE TABLE (\\w+)").matcher(sql);
    assertTrue(made.find(), file + " makes no table");
    return sql.replace(made.group(1), made.group(1) + "_again");
  }

  // B-M3: both take the locks of the files themselves, and undo what they made.
  @Test
  @TestSecurity(
      user = "online-schema-locks",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-schema-locks")})
  void whatIsBegunWhileAMigrationRunsWaitsForItAndThenSucceeds() throws Exception {
    clock.pin(TestClock.manila(PaymentShop.TODAY + "T10:00:00"));
    try (Connection other = source.getConnection()) {
      var requests = requests(other, "online-schema-locks");
      for (String file : new TreeSet<>(WAIT.keySet())) {
        String sql = again(file);
        for (var request : requests.entrySet())
          if (WAIT.get(file).contains(request.getKey()))
            BlockedRequest.whileHeld(
                source,
                holder -> TestSql.execute(holder, sql),
                false,
                () -> done(request.getValue(), other));
          else
            try (Connection holder = source.getConnection()) {
              holder.setAutoCommit(false);
              TestSql.execute(holder, sql);
              request.getValue().work(other);
              holder.rollback();
            }
      }
    }
  }

  private static boolean done(Held request, Connection other) {
    try {
      request.work(other);
      return true;
    } catch (SQLException e) {
      throw new AssertionError(e);
    }
  }

  // B-M3: the migration comes before each statement of the request in turn.
  @Test
  @TestSecurity(
      user = "online-schema-locks-before",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-schema-locks-before")})
  void whatIsBegunBeforeAMigrationFinishesAndSoDoesTheMigration() throws Exception {
    clock.pin(TestClock.manila(PaymentShop.TODAY + "T10:00:00"));
    var pool = Executors.newSingleThreadExecutor();
    try (Connection other = source.getConnection()) {
      for (var request : requests(other, "online-schema-locks-before").entrySet()) {
        request.getValue().work(other);
        int statements =
            CountStatementHook.statementsOf(() -> done(request.getValue(), other));
        for (String file : new TreeSet<>(WAIT.keySet())) {
          String sql = again(file);
          for (int nth = 1; nth <= statements; nth++) {
            var running = new AtomicReference<Future<?>>();
            CountStatementHook.beforeStatement(nth, () -> running.set(begun(pool, sql)));
            request.getValue().work(other);
            assertFalse(CountStatementHook.disarm(), request.getKey() + " has no " + nth);
            running.get().get(30, TimeUnit.SECONDS);
          }
        }
      }
    } finally {
      CountStatementHook.disarm();
      pool.shutdownNow();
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
