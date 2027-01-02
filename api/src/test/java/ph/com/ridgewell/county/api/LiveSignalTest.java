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
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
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
}
