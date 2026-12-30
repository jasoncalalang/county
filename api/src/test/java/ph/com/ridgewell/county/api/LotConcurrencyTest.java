package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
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
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** Two that move one variant's lots at once, on real locks (plan PI12, K1 to K8). */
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

  // K8
  @Test
  @TestSecurity(
      user = "lot-sort-two",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-sort-two")})
  void twoSortsAtOncePutNoMoreIntoALotThanIsInNone() throws Exception {
    var s = shop("lot-sort-two");
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.small(), "4");
    }
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            c -> hold(c, s.small()),
            true,
            List.of(
                () -> LotApi.sort(s.small(), "3", "A1", "2027-02-20"),
                () -> LotApi.sort(s.small(), "3", "A1", "2027-02-20")));

    assertEquals(
        List.of(201, 422), answers.stream().map(Response::statusCode).sorted().toList());
    for (Response answer : answers)
      if (answer.statusCode() == 422)
        answer.then().body("errors.quantity", is("Only 1 without a lot"));
    assertEquals(List.of("A1 2027-02-20 3"), LotApi.lots(s.small()));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("lotted -3 1", "lotted 3 4"), StockShop.movements(c, s.small()));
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

  // K1
  @Test
  @TestSecurity(
      user = "lot-deliver-waits",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-deliver-waits")})
  void aDeliveryThatWaitedForAReceiptTakesWhatCameIn() throws Exception {
    var s = shop("lot-deliver-waits");
    long order;
    long lot;
    try (Connection c = source.getConnection()) {
      lot = StockShop.lot(c, s.small(), "A1", "2027-02-20", "3");
      order = s.order(c, "confirmed", StockShop.line(s.smallPack(), "8"));
    }
    BlockedRequest.whileHeld(
            source,
            c -> {
              hold(c, s.small());
              TestSql.execute(
                  c, "UPDATE stock_level SET on_hand = 13 WHERE variant_id = ?", s.small());
              TestSql.execute(c, "UPDATE stock_lot SET on_hand = 13 WHERE id = ?", lot);
            },
            true,
            () -> StockApi.onOrder(order, "deliver"))
        .then()
        .statusCode(200);
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("A1 -8 5"), StockShop.deliveredOf(c, order));
    }
    assertEquals(List.of("A1 2027-02-20 5"), LotApi.lots(s.small()));
  }

  // K2
  @Test
  @TestSecurity(
      user = "lot-deliver-two",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-deliver-two")})
  void twoDeliveriesAtOnceTakeALotOnceAndNoMoreThanItHas() throws Exception {
    var s = shop("lot-deliver-two");
    long one;
    long two;
    try (Connection c = source.getConnection()) {
      StockShop.lot(c, s.small(), "A1", "2027-02-20", "10");
      one = s.order(c, "confirmed", StockShop.line(s.smallPack(), "8"));
      two = s.order(c, "confirmed", StockShop.line(s.smallPack(), "8"));
    }
    for (Response answer :
        BlockedRequest.whileHeldByAll(
            source,
            c -> hold(c, s.small()),
            true,
            List.of(
                () -> StockApi.onOrder(one, "deliver"), () -> StockApi.onOrder(two, "deliver"))))
      answer.then().statusCode(200);
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("received 10 10", "delivered -8 2", "delivered -2 0", "delivered -6 -6"),
          StockShop.movements(c, s.small()));
      Set<String> taken = new HashSet<>(StockShop.deliveredOf(c, one));
      taken.addAll(StockShop.deliveredOf(c, two));
      assertEquals(Set.of("A1 -8 2", "A1 -2 0", "none -6 -6"), taken);
    }
    assertEquals(List.of(), LotApi.lots(s.small()));
  }

  // K6, and O1: lots with stock are no reason to refuse it any more.
  @Test
  @TestSecurity(
      user = "lot-stop-waits",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-stop-waits")})
  void turningLotsOffWaitsForAReceiptAndEmptiesTheLotItMade() throws Exception {
    var s = shop("lot-stop-waits");
    BlockedRequest.whileHeld(
            source,
            c -> {
              hold(c, s.small());
              StockShop.lot(c, s.small(), "A1", "2027-02-20", "5");
            },
            true,
            () -> LotApi.stop(s.tocino()))
        .then()
        .statusCode(200)
        .body("lotsTracked", is(false))
        .body("variants.onHand", contains(5, 0))
        .body("variants.withoutLot", contains(5, 0));
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("received 5 5", "lotted -5 0", "lotted 5 5"),
          StockShop.movements(c, s.small()));
    }
  }

  // K4
  @Test
  @TestSecurity(
      user = "lot-stop-delivery",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-stop-delivery")})
  void turningLotsOffThatWaitedForADeliveryEmptiesWhatItLeft() throws Exception {
    var s = shop("lot-stop-delivery");
    long lot;
    try (Connection c = source.getConnection()) {
      lot = StockShop.lot(c, s.small(), "A1", "2027-02-20", "10");
    }
    BlockedRequest.whileHeld(
            source,
            c -> {
              hold(c, s.small());
              TestSql.execute(
                  c, "UPDATE stock_level SET on_hand = 2 WHERE variant_id = ?", s.small());
              TestSql.execute(c, "UPDATE stock_lot SET on_hand = 2 WHERE id = ?", lot);
            },
            true,
            () -> LotApi.stop(s.tocino()))
        .then()
        .statusCode(200)
        .body("variants.onHand", contains(2, 0))
        .body("variants.withoutLot", contains(2, 0));
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("received 10 10", "lotted -2 0", "lotted 2 2"),
          StockShop.movements(c, s.small()));
    }
  }

  // K4
  @Test
  @TestSecurity(
      user = "lot-deliver-stopped",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-deliver-stopped")})
  void aDeliveryThatWaitedForLotsToBeTurnedOffTakesFromNoLot() throws Exception {
    var s = shop("lot-deliver-stopped");
    long order;
    long lot;
    try (Connection c = source.getConnection()) {
      lot = StockShop.lot(c, s.small(), "A1", "2027-02-20", "10");
      order = s.order(c, "confirmed", StockShop.line(s.smallPack(), "8"));
    }
    BlockedRequest.whileHeld(
            source,
            c -> {
              hold(c, s.small());
              TestSql.execute(c, "UPDATE stock_lot SET on_hand = 0 WHERE id = ?", lot);
              TestSql.execute(
                  c, "UPDATE product SET lots_tracked = false WHERE id = ?", s.tocino());
            },
            true,
            () -> StockApi.onOrder(order, "deliver"))
        .then()
        .statusCode(200);
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("none -8 2"), StockShop.deliveredOf(c, order));
    }
  }

  // K7
  @Test
  @TestSecurity(
      user = "lot-correct-first",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-correct-first")})
  void aReceiptThatWaitedForACorrectionAddsToTheLotItNowNames() throws Exception {
    var s = shop("lot-correct-first");
    long lot;
    try (Connection c = source.getConnection()) {
      lot = StockShop.lot(c, s.small(), "X", null, "3");
    }
    BlockedRequest.whileHeld(
            source,
            c -> {
              hold(c, s.small());
              TestSql.execute(
                  c,
                  "UPDATE stock_lot SET code = 'A1', expires_on = '2027-02-20' WHERE id = ?",
                  lot);
            },
            true,
            () -> LotApi.receive(s.small(), "received", "5", "A1", "2027-02-20"))
        .then()
        .statusCode(201)
        .body("lot.id", is((int) lot))
        .body("lot.onHand", is(8));
    assertEquals(List.of("A1 2027-02-20 8"), LotApi.lots(s.small()));
  }

  // K7
  @Test
  @TestSecurity(
      user = "lot-correct-waits",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-correct-waits")})
  void aCorrectionThatWaitedForAReceiptOfThatCodeAndDateIsRefused() throws Exception {
    var s = shop("lot-correct-waits");
    long lot;
    try (Connection c = source.getConnection()) {
      lot = StockShop.lot(c, s.small(), "X", null, "3");
    }
    BlockedRequest.whileHeld(
            source,
            c -> {
              hold(c, s.small());
              StockShop.lot(c, s.small(), "A1", "2027-02-20", "5");
            },
            true,
            () -> LotApi.correct(lot, "a1", "2027-02-20"))
        .then()
        .statusCode(409)
        .body("detail", is("Another lot has this code and date"));
    assertEquals(List.of("A1 2027-02-20 5", "X null 3"), LotApi.lots(s.small()));
  }

  // K7: whichever comes first, never two lots of one code and date.
  @Test
  @TestSecurity(
      user = "lot-correct-both",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-correct-both")})
  void aCorrectionAndAReceiptAtOnceLeaveOneLotOfACodeAndDate() throws Exception {
    var s = shop("lot-correct-both");
    long lot;
    try (Connection c = source.getConnection()) {
      lot = StockShop.lot(c, s.small(), "X", null, "3");
    }
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            c -> hold(c, s.small()),
            true,
            List.of(
                () -> LotApi.correct(lot, "A1", "2027-02-20"),
                () -> LotApi.receive(s.small(), "received", "5", "A1", "2027-02-20")));
    answers.getLast().then().statusCode(201);
    boolean corrected = answers.getFirst().statusCode() == 200;
    if (!corrected) answers.getFirst().then().statusCode(409);
    assertEquals(
        corrected
            ? List.of("A1 2027-02-20 8")
            : List.of("A1 2027-02-20 5", "X null 3"),
        LotApi.lots(s.small()));
  }

  // K7
  @Test
  @TestSecurity(
      user = "lot-stop-accept",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-stop-accept")})
  void turningLotsOffAndAcceptingAQuoteForTheVariantDoNotDeadlock() throws Exception {
    var s = shop("lot-stop-accept");
    try (Connection c = source.getConnection()) {
      StockShop.lot(c, s.small(), "A1", "2027-02-20", "10");
    }
    long quote =
        StockQuoteApiTest.sent(s, SellingUnitOrderingApiTest.by(s.smallPack(), "8"));
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            c -> hold(c, s.small()),
            true,
            List.of(
                () -> LotApi.stop(s.tocino()),
                () -> StockQuoteApiTest.accept(s.rosaToken(), quote)));
    answers.getFirst().then().statusCode(200).body("lotsTracked", is(false));
    answers.getLast().then().statusCode(201);
    StockApi.ofProduct(s.tocino())
        .then()
        .body("variants.onHand", contains(10, 0))
        .body("variants.committed", contains(8, 0));
  }

  // K6
  @Test
  @TestSecurity(
      user = "lot-receive-waits",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-receive-waits")})
  void aReceiptThatWaitedForLotsToBeTurnedOffIsRefused() throws Exception {
    var s = shop("lot-receive-waits");
    BlockedRequest.whileHeld(
            source,
            c ->
                TestSql.execute(
                    c, "UPDATE product SET lots_tracked = false WHERE id = ?", s.tocino()),
            true,
            () -> LotApi.receive(s.small(), "received", "5", "A1", null))
        .then()
        .statusCode(409)
        .body("detail", is("Lots are not tracked for this product"));
    StockApi.ofProduct(s.tocino()).then().body("variants.onHand", contains(0, 0));
  }
}
