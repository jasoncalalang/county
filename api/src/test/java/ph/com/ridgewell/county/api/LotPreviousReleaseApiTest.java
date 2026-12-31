package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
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

/** What the release before lots leaves behind when it runs on their schema (plan PI12, P1, P2). */
@QuarkusTest
class LotPreviousReleaseApiTest {
  @Inject AgroalDataSource source;

  /** A shop that tracks tocino by lot: 4 of the 250 g in no lot and 10 in a lot. */
  private static StockShop shop(Connection c, String subject) throws SQLException {
    var shop = StockShop.make(c, subject);
    StockShop.track(c, shop.small(), "4");
    StockShop.lots(c, shop.tocino());
    StockShop.lot(c, shop.small(), "A1", null, "10");
    return shop;
  }

  /** The previous release delivers 7 of the 250 g: it lowers the level and names no lot. */
  private static void deliverSeven(Connection c, StockShop s) throws SQLException {
    long order = s.order(c, "delivered", StockShop.line(s.smallPack(), "7"));
    TestSql.execute(
        c, "UPDATE stock_level SET on_hand = on_hand - 7 WHERE variant_id = ?", s.small());
    TestSql.execute(
        c,
        "INSERT INTO stock_movement(tenant_id,branch_id,variant_id,change,on_hand_after,"
            + "reason,order_id,actor_user_id,at) SELECT b.id, "
            + TestSql.firstBranch("b.id")
            + ", ?, -7, 7, 'delivered', ?, b.owner_user_id, now() FROM business b WHERE b.id = ?",
        s.small(),
        order,
        s.tenant());
  }

  // P1
  @Test
  @TestSecurity(
      user = "lot-previous-deliver",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-previous-deliver")})
  void aDeliveryThatKnewNoLotsIsTakenFromTheGoodsInNone() throws SQLException {
    StockShop s;
    try (Connection c = source.getConnection()) {
      s = shop(c, "lot-previous-deliver");
      deliverSeven(c, s);
    }
    StockApi.ofProduct(s.tocino())
        .then()
        .statusCode(200)
        .body("variants.onHand", contains(7, 0))
        .body("variants.withoutLot", contains(-3, 0));
    StockApi.list("").then().statusCode(200).body("items.withoutLot", hasItem(-3));
    assertEquals(List.of("A1 null 10"), LotApi.lots(s.small()));
    StockApi.movements(s.small(), "")
        .then()
        .statusCode(200)
        .body("items.reason", contains("delivered", "received"))
        .body("items[0].lotId", nullValue());
    StockApi.openOrders(s.small()).then().statusCode(200);
  }

  // P1: 7 are left, all of them in A1. deploy/README.md asks for the two counts in this order.
  @Test
  @TestSecurity(
      user = "lot-previous-count",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-previous-count")})
  void aCountOfTheLotLeavesTheShortageAndACountOfTheVariantAfterItClearsIt()
      throws SQLException {
    StockShop s;
    try (Connection c = source.getConnection()) {
      s = shop(c, "lot-previous-count");
      deliverSeven(c, s);
    }
    int lot = LotApi.list(s.small()).path("items[0].id");
    LotApi.count(lot, "7", "10")
        .then()
        .statusCode(201)
        .body("lot.onHand", is(7))
        .body("level.onHand", is(4))
        .body("level.withoutLot", is(-3));
    StockApi.count(s.small(), "7", "4")
        .then()
        .statusCode(201)
        .body("level.onHand", is(7))
        .body("level.withoutLot", is(0));
    assertEquals(List.of("A1 null 7"), LotApi.lots(s.small()));
  }

  // P2
  @Test
  @TestSecurity(
      user = "lot-previous-stop",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-previous-stop")})
  void stockStoppedWhileLotsWereOnIsStartedAgainAndTheLotsKeepTheirFigures()
      throws SQLException {
    StockShop s;
    try (Connection c = source.getConnection()) {
      s = shop(c, "lot-previous-stop");
      TestSql.execute(c, "UPDATE product SET stock_tracked = false WHERE id = ?", s.tocino());
    }
    StockApi.start(
            s.tocino(),
            StockApi.opening(s.small(), "12", "0"),
            StockApi.opening(s.large(), "3", "0"))
        .then()
        .statusCode(200)
        .body("tracked", is(true))
        .body("lotsTracked", is(true))
        .body("variants.onHand", contains(12, 3))
        .body("variants.withoutLot", contains(2, 3));
    assertEquals(List.of("A1 null 10"), LotApi.lots(s.small()));
  }
}
