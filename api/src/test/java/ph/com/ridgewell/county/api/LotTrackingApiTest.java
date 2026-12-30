package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Turning the lots of a product on and off (plan PI12, L1 to L3). */
@QuarkusTest
class LotTrackingApiTest {
  @Inject AgroalDataSource source;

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

  // L3
  @Test
  @TestSecurity(
      user = "lot-stop",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-stop")})
  void lotsAreTurnedOffOnceNoLotHoldsStock() throws SQLException {
    var s = shop("lot-stop");
    long kept;
    try (Connection c = source.getConnection()) {
      StockShop.lots(c, s.tocino());
      StockShop.lot(c, s.small(), "A1", "2027-02-20", "0");
      kept = StockShop.lot(c, s.large(), "B7", null, "3");
    }
    var before = stored(s);
    LotApi.stop(s.tocino()).then().statusCode(409).body("detail", is("Empty the lots first"));
    assertEquals(before, stored(s));

    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE stock_lot SET on_hand = 0 WHERE id = ?", kept);
    }
    LotApi.stop(s.tocino())
        .then()
        .statusCode(200)
        .body("tracked", is(true))
        .body("lotsTracked", is(false))
        .body("variants.withoutLot", contains(40, 10));
    before = stored(s);
    LotApi.stop(s.tocino())
        .then()
        .statusCode(409)
        .body("detail", is("Lots are not tracked for this product"));
    assertEquals(before, stored(s));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("lot_tracking_stopped"), AuditRows.actions(c, s.tenant()));
    }
  }
}
