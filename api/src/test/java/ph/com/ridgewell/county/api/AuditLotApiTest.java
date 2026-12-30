package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** What the audit log keeps of the owner's decisions on lots (plan PI12, L1 and L3). */
@QuarkusTest
class AuditLotApiTest {
  private static final Instant AT = manila("2027-02-14T10:00:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  // L1 and L3
  @Test
  @TestSecurity(
      user = "audit-lots",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-lots")})
  void turningLotsOnAndOffIsRecordedOnTheProductAndARefusalIsNot() throws SQLException {
    StockShop s;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "audit-lots");
      StockShop.track(c, s.plain(), "5");
    }
    clock.pin(AT);
    LotApi.stop(s.puto()).then().statusCode(409);
    LotApi.start(s.puto()).then().statusCode(200);
    LotApi.start(s.puto()).then().statusCode(409);
    LotApi.stop(s.puto()).then().statusCode(200);
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("lot_tracking_started", "lot_tracking_stopped"),
          AuditRows.actions(c, s.tenant()));
      for (var entry : AuditRows.entries(c, s.tenant())) {
        assertEquals(s.puto(), AuditRows.id(entry, "product_id"));
        assertEquals(AuditRows.owner(c, s.tenant()), AuditRows.id(entry, "actor_user_id"));
        assertEquals(AT, AuditRows.instant(entry.get("at")));
        assertEquals(List.of(), AuditRows.changes(c, TestSql.id(entry)));
      }
    }
    given()
        .basePath("")
        .get("/api/audit-log?area=catalog")
        .then()
        .statusCode(200)
        .body("items.action", contains("lot_tracking_stopped", "lot_tracking_started"))
        .body("items.productName", contains("Puto", "Puto"));
  }
}
