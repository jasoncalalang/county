package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** What the database tells of a write to a business, and when it tells nothing (plan PI20, 3.2). */
@QuarkusTest
class LiveSignalTest {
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

  private PaymentShop shop(String owner) throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = PaymentShop.make(c, owner);
      StockShop.track(c, CatalogFixtures.firstVariant(c, s.ham()), "100");
      return s;
    }
  }

  private long variant(PaymentShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return CatalogFixtures.firstVariant(c, s.ham());
    }
  }

  @Test
  @TestSecurity(
      user = "live-signal-writes",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "live-signal-writes")})
  void aWriteNotifiesWithItsSchemaAndBusiness() throws SQLException {
    var s = shop("live-signal-writes");
    long variant = variant(s);
    Map<String, Runnable> writes = new LinkedHashMap<>();
    writes.put("a placed order", () -> NotificationApi.placed(s.rosa().token(), s.ham()));
    writes.put(
        "a confirmed order",
        () -> PaymentApi.confirm(s.rosa().placed()).then().statusCode(200));
    writes.put(
        "a stock adjustment",
        () -> StockApi.adjust(variant, "received", "5").then().statusCode(201));
    writes.put(
        "a changed business",
        () ->
            given()
                .basePath("")
                .contentType("application/json")
                .body(AccessTable.validBody("PUT settings"))
                .put("/api/settings")
                .then()
                .statusCode(200));
    try (var signals = new LiveSignals(source)) {
      Map<String, Set<String>> wanted = new TreeMap<>();
      Map<String, Set<String>> told = new TreeMap<>();
      for (var write : writes.entrySet()) {
        wanted.put(write.getKey(), Set.of(signals.of(s.tenant())));
        told.put(write.getKey(), new TreeSet<>(signals.of(write.getValue())));
      }
      assertEquals(wanted, told);
    }
  }

  /** What a signal has a tab ask again, as the 30 second poll does (plan PI20, 3.5). */
  private static List<String> reads(long variant, long lot) {
    return List.of(
        "me",
        "orders",
        "orders/counts",
        "notifications",
        "notifications/count",
        "branches",
        "stock",
        "stock/" + variant + "/movements",
        "stock/" + variant + "/lots",
        "lots/expiring",
        "lots/" + lot);
  }

  // T13: else a signal would make the next one, for ever.
  @Test
  @TestSecurity(
      user = "live-signal-reads",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "live-signal-reads")})
  void noReadASignalRunsMakesASignal() throws SQLException {
    var s = shop("live-signal-reads");
    long variant = variant(s);
    long lot;
    try (Connection c = source.getConnection()) {
      StockShop.lots(c, s.ham());
      lot = StockShop.lot(c, variant, "A1", "2027-02-20", "5");
    }
    try (var signals = new LiveSignals(source)) {
      for (String read : reads(variant, lot))
        assertEquals(
            List.of(),
            signals.of(() -> given().basePath("").get("/api/" + read).then().statusCode(200)),
            read);
    }
  }

  // T16
  @Test
  void aChangeThatRollsBackNotifiesNothing() throws SQLException {
    var s = shop("live-signal-undone");
    try (var signals = new LiveSignals(source);
        Connection c = source.getConnection()) {
      assertEquals(
          List.of(),
          signals.of(
              () ->
                  given()
                      .basePath("")
                      .contentType("application/json")
                      .body(
                          "{\"lines\":[{"
                              + CatalogFixtures.baseOf(s.ham())
                              + ",\"quantity\":1},{\"sellingUnitId\":987654321,\"quantity\":1}],"
                              + "\"idempotencyKey\":\""
                              + UUID.randomUUID()
                              + "\"}")
                      .post("/api/order/" + s.rosa().token() + "/orders")
                      .then()
                      .statusCode(404)),
          "a placement that is refused");
      c.setAutoCommit(false);
      assertEquals(
          List.of(),
          signals.of(
              () -> {
                renamed(c, s);
                sql(c::rollback);
              }),
          "a write that is undone");
      assertEquals(
          List.of(signals.of(s.tenant())),
          signals.of(
              () -> {
                renamed(c, s);
                renamed(c, s);
                sql(c::commit);
              }),
          "the same twice, and committed");
    }
  }

  private static void renamed(Connection c, PaymentShop s) {
    sql(() -> TestSql.execute(c, "UPDATE product SET name = name WHERE id = ?", s.ham()));
  }

  private interface Sql {
    void run() throws SQLException;
  }

  private static void sql(Sql work) {
    try {
      work.run();
    } catch (SQLException e) {
      throw new AssertionError(e);
    }
  }
}
