package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.StockApi.onOrder;
import static ph.com.ridgewell.county.api.StockApi.opening;
import static ph.com.ridgewell.county.api.StockShop.line;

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

/** What delivering an order does to stock, and what the other actions do not (plan PI11, L1 to L4). */
@QuarkusTest
class StockDeliveryApiTest {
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

  private List<String> movements(long variant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return StockShop.movements(c, variant);
    }
  }

  // L1
  @Test
  @TestSecurity(
      user = "stock-deliver",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-deliver")})
  void aDeliveryTakesWhatTheOrderHeldOffHandInOneMovementOfEachVariant() throws SQLException {
    var s = shop("stock-deliver-owner");
    long order;
    long staff;
    try (Connection c = source.getConnection()) {
      staff = TestOwners.addStaff(c, s.tenant(), "stock-deliver");
      StockShop.track(c, s.small(), "40");
      StockShop.track(c, s.large(), "9");
      order =
          s.order(
              c,
              "confirmed",
              line(s.smallCase(), "1"),
              line(s.putoPack(), "5"),
              line(s.largePack(), "2"),
              line(s.smallPack(), "3"));
    }
    assertEquals(
        List.of("250 g 40 27 13", "500 g 9 2 7"),
        StockApi.figures(StockApi.ofProduct(s.tocino())));
    clock.pin(AT);

    onOrder(order, "deliver").then().statusCode(200).body("status", is("delivered"));

    assertEquals(
        List.of("250 g 13 0 13", "500 g 7 0 7"),
        StockApi.figures(StockApi.ofProduct(s.tocino())));
    assertEquals(List.of("delivered -27 13"), movements(s.small()));
    assertEquals(List.of("delivered -2 7"), movements(s.large()));
    assertEquals(List.of(), movements(s.plain()));
    try (Connection c = source.getConnection()) {
      for (var movement :
          TestSql.rows(c, "SELECT * FROM stock_movement WHERE tenant_id = ?", s.tenant())) {
        assertEquals(order, AuditRows.id(movement, "order_id"));
        assertEquals(staff, AuditRows.id(movement, "actor_user_id"));
        assertEquals(AT, AuditRows.instant(movement.get("at")));
      }
    }
  }

  // L2
  @Test
  @TestSecurity(
      user = "stock-deliver-more",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-deliver-more")})
  void aDeliveryOfMoreThanIsOnHandIsNeverRefused() throws SQLException {
    var s = shop("stock-deliver-more");
    long few;
    long most;
    try (Connection c = source.getConnection()) {
      long sack = UnitFixtures.unit(c, s.tenant(), "Sack", false);
      long thousand = SellingUnitFixtures.sold(c, s.plain(), sack, 1000, "1");
      StockShop.track(c, s.small(), "2");
      few = s.order(c, "confirmed", line(s.smallPack(), "5"));
      most = s.order(c, "confirmed", line(thousand, "9999"), line(s.putoPack(), "9999"));
    }
    onOrder(few, "deliver").then().statusCode(200);
    assertEquals(List.of("delivered -5 -3"), movements(s.small()));

    StockApi.start(s.puto(), opening(s.plain(), "0", "10008999")).then().statusCode(200);
    onOrder(most, "deliver").then().statusCode(200);
    assertEquals(
        List.of("opening 0 0", "delivered -10008999 -10008999"), movements(s.plain()));
  }

  // L4
  @Test
  @TestSecurity(
      user = "stock-deliver-later",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-deliver-later")})
  void whatCountsIsWhetherTheProductIsTrackedWhenTheOrderIsDelivered() throws SQLException {
    var s = shop("stock-deliver-later");
    long before;
    long while_;
    try (Connection c = source.getConnection()) {
      before = s.order(c, "confirmed", line(s.putoPack(), "4"));
      while_ = s.order(c, "confirmed", line(s.putoPack(), "3"));
    }
    StockApi.start(s.puto(), opening(s.plain(), "10", "7")).then().statusCode(200);
    onOrder(before, "deliver").then().statusCode(200);
    StockApi.stop(s.puto()).then().statusCode(200);
    onOrder(while_, "deliver").then().statusCode(200);
    assertEquals(List.of("opening 10 10", "delivered -4 6"), movements(s.plain()));
    assertEquals(List.of(" 6 0 6"), StockApi.figures(StockApi.ofProduct(s.puto())));
  }

  // L3
  @Test
  @TestSecurity(
      user = "stock-no-delivery",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-no-delivery")})
  void nothingElseThatIsDoneToAnOrderMovesStock() throws SQLException {
    var s = shop("stock-no-delivery");
    long kept;
    long cancelled;
    long withdrawn;
    long delivered;
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.plain(), "40");
      kept = s.order(c, "placed", line(s.putoPack(), "1"));
      cancelled = s.order(c, "placed", line(s.putoPack(), "2"));
      withdrawn = s.order(c, "placed", line(s.putoPack(), "4"));
      delivered = s.order(c, "delivered", line(s.putoPack(), "8"));
    }
    assertEquals(List.of(" 40 7 33"), StockApi.figures(StockApi.ofProduct(s.puto())));

    onOrder(kept, "deliver").then().statusCode(409);
    onOrder(kept, "confirm").then().statusCode(200);
    onOrder(cancelled, "cancel").then().statusCode(200);
    given()
        .basePath("")
        .post("/api/order/" + s.rosaToken() + "/orders/" + withdrawn + "/cancel")
        .then()
        .statusCode(200);
    onOrder(delivered, "mark-paid").then().statusCode(200);

    assertEquals(List.of(), movements(s.plain()));
    assertEquals(List.of(" 40 1 39"), StockApi.figures(StockApi.ofProduct(s.puto())));
  }

  // Plan PI15, A-K1: the order was placed at the first branch, before its reseller moved to Cebu.
  @Test
  @TestSecurity(
      user = "stock-deliver-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-deliver-branch")})
  void aDeliveryTakesFromTheBranchItsOrderIsAt() throws SQLException {
    var s = shop("stock-deliver-branch");
    long main;
    long order;
    try (Connection c = source.getConnection()) {
      main = BranchFixtures.first(c, s.tenant());
      StockShop.track(c, s.small(), "40");
      order = s.order(c, "confirmed", line(s.smallPack(), "3"));
      BranchFixtures.move(c, s.rosa(), BranchFixtures.cebu(c, s.tenant()));
    }
    onOrder(order, "deliver").then().statusCode(200);
    assertEquals(List.of("delivered -3 37"), movements(s.small()));
    StockApi.movements(s.small(), "")
        .then()
        .statusCode(200)
        .body("items.branchId", contains((int) main));
  }
}
