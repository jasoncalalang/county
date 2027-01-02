package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.persistence.Accounts;

/**
 * The migrations of texts over a business of the release before, which goes on serving while they run
 * (plan PI19, C-M1, T25, and ADR 0009).
 */
@QuarkusTest
class SmsMigrationTest {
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

  /** What the release before wrote, every column it knows. */
  private static List<Object> written(Connection c) throws SQLException {
    List<Object> rows = new ArrayList<>();
    for (String table : List.of("business", "sales_order", "order_event"))
      rows.add(TestSql.rows(c, "SELECT to_jsonb(t)::text AS row FROM " + table + " t ORDER BY 1"));
    rows.add(TestSql.rows(c, "SELECT (to_jsonb(t) - 'sms')::text AS row FROM reseller t ORDER BY 1"));
    return rows;
  }

  private void onlyAdds(String migration, String table) throws Exception {
    try (var scratch = MigrationScratch.before(source, migration)) {
      Connection c = scratch.connection();
      var s = PaymentShop.make(c, "sms-" + migration);
      var before = written(c);

      scratch.migrate();

      assertEquals(before, written(c));
      assertEquals(List.of(), TestSql.rows(c, "SELECT * FROM " + table));
      // As the release before adds a reseller, takes their order and confirms it.
      long nena = ReportFixtures.reseller(c, s.tenant(), "Nena", "+639171234569");
      long order =
          ListFixtures.order(
              c, s.tenant(), nena, s.ham(), 99, "placed", LocalDate.parse("2027-01-02"));
      assertEquals(
          1,
          TestSql.execute(c, "UPDATE sales_order SET status = 'confirmed' WHERE id = ?", order));
    }
  }

  @Test
  void theConnectionsAreAddedEmptyAndTheReleaseBeforeStillWrites() throws Exception {
    onlyAdds("sms_connections", "sms_connection");
  }

  @Test
  void theTextsAreAddedEmptyAndTheReleaseBeforeStillWrites() throws Exception {
    onlyAdds("sms_messages", "sms_message");
  }

  // ADR 0028, 17: nobody is texted until the owner says so.
  @Test
  void everyResellerIsOffAndTheReleaseBeforeStillAddsOne() throws Exception {
    onlyAdds("reseller_sms", "reseller WHERE sms");
  }

  /** What a pod does at any moment: what it needs first, and then the request itself. */
  private record Serving(Runnable before, Runnable request) {}

  /** A placement, a confirm, a link that is read, and a first sign-in. */
  private Map<String, Serving> requests(Connection c, String owner) throws SQLException {
    var s = PaymentShop.make(c, owner);
    String rosa = "/api/order/" + s.rosa().token();
    Map<String, Serving> requests = new LinkedHashMap<>();
    requests.put(
        "a placement",
        new Serving(
            () -> {},
            () ->
                given()
                    .basePath("")
                    .contentType("application/json")
                    .body(
                        "{\"lines\":[{"
                            + CatalogFixtures.baseOf(s.ham())
                            + ",\"quantity\":1}],\"idempotencyKey\":\""
                            + UUID.randomUUID()
                            + "\"}")
                    .post(rosa + "/orders")
                    .then()
                    .statusCode(201)));
    requests.put(
        "a confirm",
        new Serving(
            () -> placedAgain(c, s.rosa().placed()),
            () -> PaymentApi.confirm(s.rosa().placed()).then().statusCode(200)));
    requests.put(
        "a link",
        new Serving(() -> {}, () -> given().basePath("").get(rosa).then().statusCode(200)));
    requests.put(
        "a first sign-in",
        new Serving(
            () -> {},
            () ->
                accounts.create(
                    "sms-" + UUID.randomUUID(),
                    new Requests.Settings("Nena's", "16:00", Set.of(1, 2, 3)))));
    return requests;
  }

  private static void placedAgain(Connection c, long order) {
    try {
      TestSql.execute(c, "UPDATE sales_order SET status = 'placed' WHERE id = ?", order);
    } catch (SQLException e) {
      throw new AssertionError(e);
    }
  }

  /** The files, and which requests wait for the one busy table a file locks. */
  private static final Map<String, Set<String>> WAIT = waits();

  private static Map<String, Set<String>> waits() {
    Map<String, Set<String>> waits = new LinkedHashMap<>();
    waits.put("V37__sms_connections.sql", Set.of("a placement", "a first sign-in"));
    waits.put("V38__reseller_sms.sql", Set.of("a placement", "a confirm", "a link"));
    waits.put("V39__sms_messages.sql", Set.of("a placement", "a confirm"));
    return waits;
  }

  /** The file for other names: a pod of the release before never asks for those it has here. */
  private static String again(String file) throws IOException {
    Path path = Path.of("src/main/resources/db/migration").resolve(file);
    assertTrue(Files.exists(path), "there is no " + file);
    return Files.readString(path).replaceAll("\\bsms", "again_sms");
  }

  @Test
  @TestSecurity(
      user = "sms-locks",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-locks")})
  void whatIsBegunWhileAMigrationRunsWaitsForItAndThenSucceeds() throws Exception {
    try (Connection other = source.getConnection()) {
      var requests = requests(other, "sms-locks");
      for (var file : WAIT.entrySet()) {
        String sql = again(file.getKey());
        for (var request : requests.entrySet()) {
          request.getValue().before().run();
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

  @Test
  @TestSecurity(
      user = "sms-locks-before",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-locks-before")})
  void whatIsBegunBeforeAMigrationFinishesAndSoDoesTheMigration() throws Exception {
    var pool = Executors.newSingleThreadExecutor();
    try (Connection other = source.getConnection()) {
      var requests = requests(other, "sms-locks-before");
      for (String file : WAIT.keySet())
        for (var request : requests.entrySet())
          BlockedMigration.beforeEveryStatement(
              source,
              pool,
              request.getKey(),
              request.getValue().before(),
              request.getValue().request(),
              again(file));
    } finally {
      CountStatementHook.disarm();
      pool.shutdownNow();
    }
  }
}
