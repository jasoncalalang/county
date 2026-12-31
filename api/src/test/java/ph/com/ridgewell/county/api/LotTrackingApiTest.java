package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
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
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** Turning the lots of a product on and off (plan PI12, L1 to L3 and O1). */
@QuarkusTest
class LotTrackingApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  /** A shop with 40 of the 250 g on hand and 7 of the 500 g; puto is not tracked. */
  private StockShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var shop = StockShop.make(c, subject);
      StockShop.track(c, shop.small(), "40");
      StockShop.track(c, shop.large(), "7");
      return shop;
    }
  }

  private List<Object> stored(StockShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return s.stored(c);
    }
  }

  // L1
  @Test
  @TestSecurity(
      user = "lot-start",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-start")})
  void whatIsOnHandWhenLotsAreTurnedOnIsInNoLot() throws SQLException {
    var s = shop("lot-start");
    LotApi.start(s.tocino())
        .then()
        .statusCode(200)
        .body("productId", is((int) s.tocino()))
        .body("tracked", is(true))
        .body("lotsTracked", is(true))
        .body("variants.lotsTracked", contains(true, true))
        .body("variants.onHand", contains(40, 7))
        .body("variants.withoutLot", contains(40, 7));
    StockApi.ofProduct(s.tocino()).then().statusCode(200).body("lotsTracked", is(true));
    try (Connection c = source.getConnection()) {
      for (long variant : new long[] {s.small(), s.large()})
        assertEquals(List.of(), StockShop.movements(c, variant));
      assertEquals(List.of("lot_tracking_started"), AuditRows.actions(c, s.tenant()));
    }
  }

  // L2
  @Test
  @TestSecurity(
      user = "lot-start-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-start-refused")})
  void lotsAreTurnedOnOnceAndOnlyForATrackedProduct() throws SQLException {
    var s = shop("lot-start-refused");
    var before = stored(s);
    LotApi.start(s.puto()).then().statusCode(409).body("detail", is("Track stock first"));
    assertEquals(before, stored(s));

    LotApi.start(s.tocino()).then().statusCode(200);
    before = stored(s);
    LotApi.start(s.tocino()).then().statusCode(409).body("detail", is("Lots are already tracked"));
    assertEquals(before, stored(s));
  }

  /** The clock of these is pinned: 13 February 2027 has passed and the 20th has not. */
  private StockShop onTheFourteenth(String subject) throws SQLException {
    clock.pin(manila("2027-02-14T10:00:00"));
    try (Connection c = source.getConnection()) {
      return StockShop.make(c, subject);
    }
  }

  // O1 and P3
  @Test
  @TestSecurity(
      user = "lot-stop",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-stop")})
  void turningLotsOffEmptiesEachIntoTheGoodsInNoLotExpiredOnesToo() throws SQLException {
    var s = onTheFourteenth("lot-stop");
    StockApi.start(
            s.tocino(),
            StockApi.opening(s.small(), "11", "0"),
            StockApi.opening(s.large(), "7", "0"))
        .then()
        .statusCode(200);
    LotApi.start(s.tocino()).then().statusCode(200);
    LotApi.receive(s.small(), "received", "5", "A1", "2027-02-20").then().statusCode(201);
    LotApi.receive(s.small(), "received", "4", "B7", "2027-02-13").then().statusCode(201);
    LotApi.receive(s.large(), "received", "3", "C9", null).then().statusCode(201);
    try (Connection c = source.getConnection()) {
      s.order(c, "placed", StockShop.line(s.smallPack(), "6"));
      StockShop.lot(c, s.small(), "Empty", null, "0");
    }
    StockApi.ofProduct(s.tocino())
        .then()
        .body("variants.expired", contains(4, 0))
        .body("variants.available", contains(10, 10));

    // AV1, T20: what was expired is in no lot now, which never expires.
    LotApi.stop(s.tocino())
        .then()
        .statusCode(200)
        .body("tracked", is(true))
        .body("lotsTracked", is(false))
        .body("variants.expired", contains(0, 0))
        .body("variants.available", contains(14, 10))
        .body("variants.onHand", contains(20, 10))
        .body("variants.withoutLot", contains(20, 10))
        .body("variants.committed", contains(6, 0));
    assertEquals(List.of(), LotApi.lots(s.small()));
    StockApi.movements(s.small(), "?limit=4")
        .then()
        .statusCode(200)
        .body("items.reason", everyItem(is("lotted")))
        .body("items.change", contains(4, -4, 5, -5))
        .body("items.onHandAfter", contains(20, 16, 20, 15))
        .body("items.lotCode", contains(nullValue(), is("B7"), nullValue(), is("A1")))
        .body("items.at", everyItem(is("2027-02-14T02:00:00Z")));
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("A1 2027-02-20 0", "B7 2027-02-13 0", "C9 null 0", "Empty null 0"),
          TestSql.rows(
                  c,
                  "SELECT code || ' ' || coalesce(expires_on::text, 'null') || ' ' ||"
                      + " trim_scale(on_hand) AS l FROM stock_lot WHERE tenant_id = ? ORDER BY id",
                  s.tenant())
              .stream()
              .map(row -> row.get("l"))
              .toList(),
          "a lot keeps its code and its date");
      assertEquals(
          List.of(
              List.of("level 0", "A1 0", "B7 0", "Empty 0"), List.of("level 0", "C9 0")),
          List.of(StockShop.outOfStep(c, s.small()), StockShop.outOfStep(c, s.large())));
      assertEquals(
          List.of("stock_tracking_started", "lot_tracking_started", "lot_tracking_stopped"),
          AuditRows.actions(c, s.tenant()));
    }
  }

  // L3
  @Test
  @TestSecurity(
      user = "lot-stop-again",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-stop-again")})
  void lotsAreTurnedOffOnce() throws SQLException {
    var s = shop("lot-stop-again");
    try (Connection c = source.getConnection()) {
      StockShop.lots(c, s.tocino());
      StockShop.lot(c, s.small(), "A1", "2027-02-20", "0");
    }
    LotApi.stop(s.tocino())
        .then()
        .statusCode(200)
        .body("lotsTracked", is(false))
        .body("variants.withoutLot", contains(40, 7));
    var before = stored(s);
    LotApi.stop(s.tocino())
        .then()
        .statusCode(409)
        .body("detail", is("Lots are not tracked for this product"));
    assertEquals(before, stored(s));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("lot_tracking_stopped"), AuditRows.actions(c, s.tenant()));
      assertEquals(List.of("count 0 40"), StockShop.movements(c, s.small()));
    }
  }

  // Plan PI15, B-LT2
  @Test
  @TestSecurity(
      user = "lot-stop-two",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-stop-two")})
  void turningLotsOffEmptiesThemAtEveryBranch() throws SQLException {
    var s = onTheFourteenth("lot-stop-two");
    long main;
    long cebu;
    try (Connection c = source.getConnection()) {
      main = BranchFixtures.first(c, s.tenant());
      cebu = BranchFixtures.cebu(c, s.tenant());
      BranchFixtures.move(c, s.ben(), cebu);
    }
    StockApi.start(
            s.tocino(),
            StockApi.at(main, StockApi.opening(s.small(), "11", "0")),
            StockApi.at(cebu, StockApi.opening(s.small(), "2", "0")),
            StockApi.at(main, StockApi.opening(s.large(), "0", "0")),
            StockApi.at(cebu, StockApi.opening(s.large(), "0", "0")))
        .then()
        .statusCode(200);
    LotApi.start(s.tocino()).then().statusCode(200);
    for (long branch : new long[] {main, cebu})
      LotApi.receive(
              s.small(),
              StockApi.at(
                  branch,
                  LotApi.receipt("received", "5", "A1", "2027-02-20", null, UUID.randomUUID())))
          .then()
          .statusCode(201);

    LotApi.stop(s.tocino())
        .then()
        .statusCode(200)
        .body("variants.onHand", contains(16, 7, 0, 0))
        .body("variants.withoutLot", contains(16, 7, 0, 0));
    long order;
    try (Connection c = source.getConnection()) {
      order = s.order(c, s.ben(), 1, "confirmed", StockShop.line(s.smallPack(), "3"));
    }
    StockApi.onOrder(order, "deliver").then().statusCode(200);
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("none -3 4"), StockShop.deliveredOf(c, order));
      assertEquals("16", BranchFixtures.onHand(c, main, s.small()));
      assertEquals(
          List.of("level 0", "level 0", "A1 0", "A1 0"), StockShop.outOfStep(c, s.small()));
    }
  }
}
