package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.PGConnection;
import ph.com.ridgewell.county.TestClock;

/**
 * V40 over a business of the release before, which goes on serving while it runs (plan PI20, 3.2, and
 * ADR 0009).
 */
@QuarkusTest
class LiveMigrationTest {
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

  private static List<Object> written(Connection c) throws SQLException {
    List<Object> rows = new ArrayList<>();
    for (String table : List.of("business", "sales_order", "order_line", "reseller", "product"))
      rows.add(TestSql.rows(c, "SELECT to_jsonb(t)::text AS row FROM " + table + " t ORDER BY 1"));
    return rows;
  }

  @Test
  void v40AddsTheTriggersAndAnOlderReleaseStillWrites() throws Exception {
    try (var scratch = MigrationScratch.before(source, "change_signal")) {
      Connection c = scratch.connection();
      var s = PaymentShop.make(c, "live-migration");
      String schema = (String) TestSql.one(c, "SELECT current_schema() AS s").get("s");
      var before = written(c);

      scratch.migrate();

      assertEquals(before, written(c));
      scratch.commit();
      assertEquals(
          1,
          TestSql.execute(
              c, "UPDATE sales_order SET status = 'confirmed' WHERE id = ?", s.rosa().placed()));
      scratch.commit();

      TestSql.execute(c, "LISTEN county_changed");
      TestSql.execute(c, "INSERT INTO supplier(tenant_id,name) VALUES (?,'Mill')", s.tenant());
      scratch.commit();
      TestSql.execute(c, "DELETE FROM supplier WHERE tenant_id = ?", s.tenant());
      scratch.commit();
      List<String> told = new ArrayList<>();
      for (var each : c.unwrap(PGConnection.class).getNotifications()) told.add(each.getParameter());
      TestSql.execute(c, "UNLISTEN *");
      assertEquals(List.of(schema + ":" + s.tenant(), schema + ":" + s.tenant()), told);
    }
  }

  /** V40 under other names, because its own are there already; what it does is undone each time. */
  private static String again() throws IOException {
    return Files.readString(
            Path.of("src/main/resources/db/migration/V40__change_signal.sql"))
        .replace("county_changed", "again_changed")
        .replace("county_business_changed", "again_business_changed");
  }

  /** What a pod of the release before does at any moment, each time with an order of its own. */
  private static Map<String, Runnable> requests(Connection c, PaymentShop s) {
    Map<String, Runnable> requests = new LinkedHashMap<>();
    requests.put("a placement", () -> NotificationApi.placed(s.rosa().token(), s.ham()));
    requests.put(
        "a confirm", () -> PaymentApi.confirm(s.rosa().placed()).then().statusCode(200));
    return requests;
  }

  private static void placedAgain(Connection c, PaymentShop s) {
    try {
      TestSql.execute(
          c, "UPDATE sales_order SET status = 'placed' WHERE id = ?", s.rosa().placed());
    } catch (SQLException e) {
      throw new AssertionError(e);
    }
  }

  // V40 comes before each statement of the request in turn: a placement holds sales_order by then, and
  // wants business.
  @Test
  @TestSecurity(
      user = "live-migration-before",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "live-migration-before")})
  void whatIsBegunBeforeV40FinishesAndSoDoesV40() throws Exception {
    var pool = Executors.newSingleThreadExecutor();
    try (Connection other = source.getConnection()) {
      var s = PaymentShop.make(other, "live-migration-before");
      for (var request : requests(other, s).entrySet())
        BlockedMigration.beforeEveryStatement(
            source,
            pool,
            request.getKey(),
            () -> placedAgain(other, s),
            request.getValue(),
            again());
    } finally {
      CountStatementHook.disarm();
      pool.shutdownNow();
    }
  }

  @Test
  @TestSecurity(
      user = "live-migration-while",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "live-migration-while")})
  void whatIsBegunWhileV40RunsWaitsForItAndThenSucceeds() throws Exception {
    try (Connection other = source.getConnection()) {
      var s = PaymentShop.make(other, "live-migration-while");
      String sql = again();
      for (Runnable request : requests(other, s).values())
        BlockedRequest.whileHeld(
            source,
            holder -> TestSql.execute(holder, sql),
            false,
            () -> {
              request.run();
              return true;
            });
    }
  }

  @Test
  void v40GivesUpWhereATableIsAlwaysBusyAndHoldsNothingMeanwhile() throws Exception {
    try (Connection busy = source.getConnection();
        Connection pod = source.getConnection();
        Connection other = source.getConnection()) {
      long tenant = TestOwners.createBusiness(other, "live-migration-" + UUID.randomUUID());
      busy.setAutoCommit(false);
      TestSql.execute(busy, "LOCK TABLE unit IN ROW EXCLUSIVE MODE");
      pod.setAutoCommit(false);
      var pool = Executors.newSingleThreadExecutor();
      try {
        String sql = again();
        var running = pool.submit(() -> TestSql.execute(pod, sql));
        do
          assertEquals(
              1, TestSql.execute(other, "UPDATE business SET name = name WHERE id = ?", tenant));
        while (!running.isDone());
        var refusal = assertThrows(java.util.concurrent.ExecutionException.class, running::get);
        assertEquals("55P03", ((SQLException) refusal.getCause()).getSQLState());
      } finally {
        pool.shutdownNow();
        pod.rollback();
        busy.rollback();
      }
    }
  }
}
