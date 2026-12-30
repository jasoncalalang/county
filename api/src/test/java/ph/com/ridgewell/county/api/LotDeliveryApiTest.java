package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.StockApi.onOrder;
import static ph.com.ridgewell.county.api.StockShop.line;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** A delivery takes the lots that expire first (plan PI12, D1 to D4). */
@QuarkusTest
class LotDeliveryApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @BeforeEach
  void pinClock() {
    clock.pin(manila("2027-02-14T10:00:00"));
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  /** A shop that tracks tocino by lot, with this many of the 250 g in no lot. */
  private static StockShop shop(Connection c, String subject, String withoutLot)
      throws SQLException {
    var shop = StockShop.make(c, subject);
    StockShop.track(c, shop.small(), withoutLot);
    StockShop.lots(c, shop.tocino());
    return shop;
  }

  // D1
  @Test
  @TestSecurity(
      user = "lot-deliver",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-deliver")})
  void aDeliveryTakesTheLotsThatExpireFirstInOneMovementOfEach() throws SQLException {
    StockShop s;
    long order;
    try (Connection c = source.getConnection()) {
      s = shop(c, "lot-deliver", "4");
      StockShop.lot(c, s.small(), "Later", "2027-02-20", "10");
      StockShop.lot(c, s.small(), "Sooner", "2027-02-15", "5");
      order = s.order(c, "confirmed", line(s.smallPack(), "12"));
    }
    onOrder(order, "deliver").then().statusCode(200).body("status", is("delivered"));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("Sooner -5 14", "Later -7 7"), StockShop.deliveredOf(c, order));
    }
    assertEquals(List.of("Later 2027-02-20 3"), LotApi.lots(s.small()));
    StockApi.ofProduct(s.tocino())
        .then()
        .body("variants.onHand", contains(7, 0))
        .body("variants.withoutLot", contains(4, 0));
  }

  // D2
  @Test
  @TestSecurity(
      user = "lot-deliver-more",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-deliver-more")})
  void whatTheLotsDoNotHoldIsTakenFromTheGoodsInNoLotAndNeverRefused() throws SQLException {
    StockShop s;
    long first;
    long second;
    try (Connection c = source.getConnection()) {
      s = shop(c, "lot-deliver-more", "0");
      StockShop.lot(c, s.small(), "A1", null, "5");
      StockShop.lot(c, s.small(), "B7", "2027-02-20", "10");
      first = s.order(c, "confirmed", line(s.smallPack(), "20"));
      second = s.order(c, "confirmed", line(s.smallPack(), "20"));
    }
    onOrder(first, "deliver").then().statusCode(200);
    onOrder(second, "deliver").then().statusCode(200);
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("B7 -10 5", "A1 -5 0", "none -5 -5"), StockShop.deliveredOf(c, first));
      assertEquals(List.of("none -20 -25"), StockShop.deliveredOf(c, second));
    }
    assertEquals(List.of(), LotApi.lots(s.small()));
  }

  // D3: it is still the 14th in UTC.
  @Test
  @TestSecurity(
      user = "lot-deliver-expired",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-deliver-expired")})
  void aLotWhoseLastDayWasYesterdayInManilaIsPassedOver() throws SQLException {
    StockShop s;
    long order;
    try (Connection c = source.getConnection()) {
      s = shop(c, "lot-deliver-expired", "4");
      StockShop.lot(c, s.small(), "Yesterday", "2027-02-14", "10");
      StockShop.lot(c, s.small(), "Today", "2027-02-15", "3");
      order = s.order(c, "confirmed", line(s.smallPack(), "8"));
    }
    clock.pin(manila("2027-02-15T00:30:00"));
    onOrder(order, "deliver").then().statusCode(200);
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("Today -3 14", "none -5 9"), StockShop.deliveredOf(c, order));
    }
    assertEquals(List.of("Yesterday 2027-02-14 10"), LotApi.lots(s.small()));
  }

  // D4
  @Test
  @TestSecurity(
      user = "lot-deliver-lines",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-deliver-lines")})
  void theLinesOfAVariantArePickedTogetherAndEachVariantFromItsOwnLots() throws SQLException {
    StockShop s;
    long order;
    try (Connection c = source.getConnection()) {
      s = shop(c, "lot-deliver-lines", "0");
      StockShop.track(c, s.plain(), "10");
      StockShop.lot(c, s.small(), "A1", "2027-02-20", "20");
      StockShop.lot(c, s.small(), "B7", "2027-02-21", "20");
      StockShop.lot(c, s.large(), "C9", "2027-02-16", "6");
      order =
          s.order(
              c,
              "confirmed",
              line(s.smallPack(), "4"),
              line(s.smallCase(), "1"),
              line(s.largePack(), "2"),
              line(s.putoPack(), "3"));
    }
    onOrder(order, "deliver").then().statusCode(200);
    List<Object> before;
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("A1 -20 20", "B7 -8 12", "C9 -2 4", "none -3 7"),
          StockShop.deliveredOf(c, order));
      before = s.stored(c);
    }
    onOrder(order, "deliver").then().statusCode(409);
    try (Connection c = source.getConnection()) {
      assertEquals(before, s.stored(c));
    }
  }
}
