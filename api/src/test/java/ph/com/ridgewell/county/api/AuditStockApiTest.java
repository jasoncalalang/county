package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.StockApi.opening;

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

/**
 * What the audit log keeps of the owner's stock decisions (plan PI11, U1, U2 and P1), and that it
 * keeps nothing of a production run (plan PI13, B27).
 */
@QuarkusTest
class AuditStockApiTest {
  private static final Instant AT = manila("2026-12-24T10:15:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private StockShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return StockShop.make(c, subject);
    }
  }

  // U1
  @Test
  @TestSecurity(
      user = "audit-stock-start",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-stock-start")})
  void startingToTrackAProductIsRecordedOnItAndARefusedStartIsNot() throws SQLException {
    var s = shop("audit-stock-start");
    clock.pin(AT);
    StockApi.start(s.puto(), opening(s.plain(), "-1", "0")).then().statusCode(422);
    StockApi.start(s.puto(), opening(s.plain(), "5", "0")).then().statusCode(200);
    StockApi.start(s.puto(), opening(s.plain(), "5", "0")).then().statusCode(409);
    try (Connection c = source.getConnection()) {
      var entry = AuditRows.only(c, s.tenant());
      assertEquals("stock_tracking_started", entry.get("action"));
      assertEquals(s.puto(), AuditRows.id(entry, "product_id"));
      assertEquals(AuditRows.owner(c, s.tenant()), AuditRows.id(entry, "actor_user_id"));
      assertEquals(AT, AuditRows.instant(entry.get("at")));
      assertEquals(List.of(), AuditRows.changes(c, TestSql.id(entry)));
    }
    given()
        .basePath("")
        .get("/api/audit-log?area=catalog")
        .then()
        .statusCode(200)
        .body("items.action", contains("stock_tracking_started"))
        .body("items[0].productName", is("Puto"));
  }

  // U2
  @Test
  @TestSecurity(
      user = "audit-stock-stop",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-stock-stop")})
  void stoppingIsRecordedOnTheProductAndARefusedStopIsNot() throws SQLException {
    var s = shop("audit-stock-stop");
    StockApi.stop(s.puto()).then().statusCode(409);
    StockApi.start(s.puto(), opening(s.plain(), "5", "0")).then().statusCode(200);
    clock.pin(AT);
    StockApi.stop(s.puto()).then().statusCode(200);
    StockApi.stop(s.puto()).then().statusCode(409);
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("stock_tracking_started", "stock_tracking_stopped"),
          AuditRows.actions(c, s.tenant()));
      var entry = AuditRows.last(c, s.tenant());
      assertEquals(s.puto(), AuditRows.id(entry, "product_id"));
      assertEquals(AuditRows.owner(c, s.tenant()), AuditRows.id(entry, "actor_user_id"));
      assertEquals(AT, AuditRows.instant(entry.get("at")));
      assertEquals(List.of(), AuditRows.changes(c, TestSql.id(entry)));
    }
  }

  // P1
  @Test
  @TestSecurity(
      user = "audit-stock-reorder",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-stock-reorder")})
  void aReorderPointIsRecordedOnItsVariantWithWhatItWasAndIs() throws SQLException {
    var s = shop("audit-stock-reorder");
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.large(), "5");
    }
    clock.pin(AT);
    StockApi.reorderAt(s.large(), "12").then().statusCode(200);
    StockApi.reorderAt(s.large(), "12.000").then().statusCode(200);
    StockApi.reorderAt(s.large(), "-1").then().statusCode(422);
    StockApi.reorderAt(s.plain(), "12").then().statusCode(409);
    StockApi.reorderAt(s.large(), "0").then().statusCode(200);
    StockApi.reorderAt(s.large(), "null").then().statusCode(200);
    StockApi.reorderAt(s.large(), "null").then().statusCode(200);
    try (Connection c = source.getConnection()) {
      List<String> changes = new ArrayList<>();
      for (var entry : AuditRows.entries(c, s.tenant())) {
        assertEquals("reorder_point_changed", entry.get("action"));
        assertEquals(s.tocino(), AuditRows.id(entry, "product_id"));
        assertEquals(s.large(), AuditRows.id(entry, "variant_id"));
        assertEquals(AuditRows.owner(c, s.tenant()), AuditRows.id(entry, "actor_user_id"));
        assertEquals(AT, AuditRows.instant(entry.get("at")));
        changes.addAll(AuditRows.changes(c, TestSql.id(entry)));
      }
      assertEquals(
          List.of(
              "reorder_point null -> 12", "reorder_point 12 -> 0", "reorder_point 0 -> null"),
          changes);
    }
    given()
        .basePath("")
        .get("/api/audit-log?area=catalog")
        .then()
        .statusCode(200)
        .body("items[0].productName", is("Tocino"))
        .body("items[0].variantLabel", is("500 g"));
  }

  // Plan PI13, B27
  @Test
  @TestSecurity(
      user = "audit-production-run",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-production-run")})
  void whatWasMadeIsOnTheRunAndNotInTheLog() throws SQLException {
    var s = shop("audit-production-run");
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.plain(), "5");
      StockShop.track(c, s.loose(), "5");
      ProductionApi.record(ProductionApi.made(s.plain(), "10", RecipeShop.part(s.loose(), "1")))
          .then()
          .statusCode(201);
      ProductionApi.record("{}").then().statusCode(422);
      assertEquals(List.of(), AuditRows.entries(c, s.tenant()));
      assertEquals(List.of("produced 10 15"), StockShop.movements(c, s.plain()));
    }
  }
}
