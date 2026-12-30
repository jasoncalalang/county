package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** Two that move one variant's lots at once, on real locks (plan PI12, K1 to K6). */
@QuarkusTest
class LotConcurrencyTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @BeforeEach
  void pinClock() {
    clock.pin(TestClock.manila("2027-02-14T10:00:00"));
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  /** A shop that tracks tocino by lot, with none of it on hand. */
  private StockShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var shop = StockShop.make(c, subject);
      StockShop.track(c, shop.small(), "0");
      StockShop.lots(c, shop.tocino());
      return shop;
    }
  }

  /** Holds a variant's level for writing, as every action that moves it does. */
  private static void hold(Connection c, long variant) throws SQLException {
    TestSql.one(c, "SELECT id FROM stock_level WHERE variant_id = ? FOR NO KEY UPDATE", variant);
  }

  // K5
  @Test
  @TestSecurity(
      user = "lot-receive-twice",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-receive-twice")})
  void oneReceiptSentTwiceAtOnceIsMadeOnce() throws Exception {
    var s = shop("lot-receive-twice");
    String body = LotApi.receipt("received", "5", "A1", "2027-02-20", null, UUID.randomUUID());
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            c -> hold(c, s.small()),
            true,
            List.of(() -> LotApi.receive(s.small(), body), () -> LotApi.receive(s.small(), body)));

    assertEquals(
        List.of(200, 201), answers.stream().map(Response::statusCode).sorted().toList());
    for (Response answer : answers)
      answer
          .then()
          .body("movement.id", is((int) answers.getFirst().path("movement.id")))
          .body("level.onHand", is(5))
          .body("lot.onHand", is(5));
    assertEquals(List.of("A1 2027-02-20 5"), LotApi.lots(s.small()));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("received 5 5"), StockShop.movements(c, s.small()));
    }
  }

  /** A lot of 10 counted at 9, while a delivery takes 3 of it. */
  private Response countedWhileDelivering(StockShop s, boolean commit) throws Exception {
    long lot;
    try (Connection c = source.getConnection()) {
      lot = StockShop.lot(c, s.small(), "A1", "2027-02-20", "10");
    }
    return BlockedRequest.whileHeld(
        source,
        c -> {
          hold(c, s.small());
          TestSql.execute(
              c, "UPDATE stock_level SET on_hand = 7 WHERE variant_id = ?", s.small());
          TestSql.execute(c, "UPDATE stock_lot SET on_hand = 7 WHERE id = ?", lot);
        },
        commit,
        () -> LotApi.count(lot, "9", "10"));
  }

  // K3
  @Test
  @TestSecurity(
      user = "lot-count-waits",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-count-waits")})
  void aLotCountThatWaitedForADeliveryIsRefusedWithWhatTheLotHoldsNow() throws Exception {
    var s = shop("lot-count-waits");
    countedWhileDelivering(s, true)
        .then()
        .statusCode(409)
        .body("detail", is("This lot now holds 7"));
    assertEquals(List.of("A1 2027-02-20 7"), LotApi.lots(s.small()));
  }

  // K3
  @Test
  @TestSecurity(
      user = "lot-count-undone",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-count-undone")})
  void aLotCountThatWaitedForADeliveryThatFailedIsSaved() throws Exception {
    countedWhileDelivering(shop("lot-count-undone"), false)
        .then()
        .statusCode(201)
        .body("lot.onHand", is(9));
  }
}
