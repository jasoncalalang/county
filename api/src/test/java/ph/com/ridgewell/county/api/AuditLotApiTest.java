package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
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
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** What the audit log keeps of the owner's decisions on lots (plan PI12, L1, L3 and U1). */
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

  // U1
  @Test
  @TestSecurity(
      user = "audit-lot-corrected",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-lot-corrected")})
  void aCorrectionIsRecordedOnTheVariantWithTheLotsCodeAndDateBeforeAndAfter()
      throws SQLException {
    StockShop s;
    long lot;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "audit-lot-corrected");
      StockShop.track(c, s.small(), "0");
      StockShop.lots(c, s.tocino());
      lot = StockShop.lot(c, s.small(), "A1", "2028-02-14", "6");
      StockShop.lot(c, s.small(), "B7", "2028-02-14", "4");
    }
    clock.pin(AT);
    LotApi.correct(lot, "B7", "2028-02-14").then().statusCode(409);
    LotApi.correct(lot, "", null).then().statusCode(422);
    LotApi.correct(lot, "A1", "2027-02-14").then().statusCode(200);
    LotApi.correct(lot, "A1", "2027-02-14").then().statusCode(200);
    LotApi.correct(lot, "a1", "2027-02-14").then().statusCode(200);
    LotApi.correct(lot, null, "2027-02-14").then().statusCode(200);
    LotApi.correct(lot, "A1", null).then().statusCode(200);
    try (Connection c = source.getConnection()) {
      List<String> changes = new ArrayList<>();
      for (var entry : AuditRows.entries(c, s.tenant())) {
        assertEquals("lot_corrected", entry.get("action"));
        assertEquals(s.tocino(), AuditRows.id(entry, "product_id"));
        assertEquals(s.small(), AuditRows.id(entry, "variant_id"));
        assertEquals(AuditRows.owner(c, s.tenant()), AuditRows.id(entry, "actor_user_id"));
        assertEquals(AT, AuditRows.instant(entry.get("at")));
        changes.addAll(AuditRows.changes(c, TestSql.id(entry)));
      }
      assertEquals(
          List.of(
              "lot_code A1 -> A1", "lot_expiry 2028-02-14 -> 2027-02-14",
              "lot_code A1 -> a1", "lot_expiry 2027-02-14 -> 2027-02-14",
              "lot_code a1 -> ", "lot_expiry 2027-02-14 -> 2027-02-14",
              "lot_code  -> A1", "lot_expiry 2027-02-14 -> "),
          changes);
    }
    given()
        .basePath("")
        .get("/api/audit-log?area=catalog")
        .then()
        .statusCode(200)
        .body("items[0].action", is("lot_corrected"))
        .body("items[0].productName", is("Tocino"))
        .body("items[0].variantLabel", is("250 g"))
        .body("items[0].changes.field", contains("lot_code", "lot_expiry"))
        .body("items[0].changes.from", contains("", "2027-02-14"))
        .body("items[0].changes.to", contains("A1", ""));
  }
}
