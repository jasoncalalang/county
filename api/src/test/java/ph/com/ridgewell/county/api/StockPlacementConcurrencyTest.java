package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.by;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.place;
import static ph.com.ridgewell.county.api.StockApi.opening;
import static ph.com.ridgewell.county.api.StockPlacementApiTest.refused;
import static ph.com.ridgewell.county.api.StockShop.line;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** Orders placed while the stock they need is moving, on real locks (plan PI11, H1 to H6). */
@QuarkusTest
class StockPlacementConcurrencyTest {
  private static final String LEVEL =
      "SELECT id FROM stock_level WHERE variant_id = ? FOR NO KEY UPDATE";

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  /** A shop with this much of the 250 g Tocino, tracked. */
  private StockShop shop(String subject, String onHand) throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = StockShop.make(c, subject);
      StockShop.track(c, s.small(), onHand);
      return s;
    }
  }

  private static void hold(Connection c, long variant) throws SQLException {
    TestSql.one(c, LEVEL, variant);
  }

  /** Removes 5 of the 250 g Tocino, as an adjustment that has not committed yet. */
  private static BlockedRequest.Held removingFive(StockShop s) {
    return c -> {
      hold(c, s.small());
      TestSql.execute(
          c, "UPDATE stock_level SET on_hand = on_hand - 5 WHERE variant_id = ?", s.small());
    };
  }

  // H1
  @Test
  void ofTwoOrdersAtOnceForWhatOneCanHaveOneIsRefused() throws Exception {
    var s = shop("stock-race-two", "10");
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            c -> TestSql.one(c, "SELECT id FROM business WHERE id = ? FOR UPDATE", s.tenant()),
            true,
            List.of(
                () -> place(s.rosaToken(), by(s.smallPack(), "7")),
                () -> place(s.benToken(), by(s.smallPack(), "7"))));

    assertEquals(
        List.of(201, 422), answers.stream().map(Response::statusCode).sorted().toList());
    for (Response answer : answers)
      if (answer.statusCode() == 422)
        refused(answer, Map.of("lines[0].quantity", "Only 3 Pack of Tocino 250 g left"));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("1 placed", "next 2"), s.orderBook(c));
    }
  }

  // H2
  @Test
  void aPlacementThatWaitedForARemovalIsHeldToWhatItLeft() throws Exception {
    var s = shop("stock-race-removed", "10");
    var answer =
        BlockedRequest.whileHeldByAll(
                source,
                removingFive(s),
                holder ->
                    assertEquals(
                        List.of(),
                        TestSql.rows(
                            holder,
                            "SELECT id FROM product WHERE id = ? FOR NO KEY UPDATE SKIP LOCKED",
                            s.tocino()),
                        "the placement waits without its product"),
                true,
                List.of(() -> place(s.rosaToken(), by(s.smallPack(), "8"))))
            .getFirst();
    refused(answer, Map.of("lines[0].quantity", "Only 5 Pack of Tocino 250 g left"));
  }

  // H2
  @Test
  void aPlacementThatWaitedForARemovalThatFailedGoesThrough() throws Exception {
    var s = shop("stock-race-undone", "10");
    BlockedRequest.whileHeld(
            source,
            removingFive(s),
            false,
            () -> place(s.rosaToken(), by(s.smallPack(), "8")))
        .then()
        .statusCode(201)
        .body("number", is(1));
  }

  /** Rosa's acceptance of a quote for 8 of the 250 g Tocino, sent while this work is held. */
  private Response acceptingEight(StockShop s, BlockedRequest.Held work, boolean commit)
      throws Exception {
    long quote = StockQuoteApiTest.sent(s, by(s.smallPack(), "8"));
    return BlockedRequest.whileHeld(
        source, work, commit, () -> StockQuoteApiTest.accept(s.rosaToken(), quote));
  }

  // H3
  @Test
  @TestSecurity(
      user = "stock-race-quote",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-race-quote")})
  void anAcceptanceThatWaitedForARemovalIsHeldToWhatItLeft() throws Exception {
    var s = shop("stock-race-quote", "10");
    refused(
        acceptingEight(s, removingFive(s), true),
        Map.of("lines[0].quantity", "Only 5 Pack of Tocino 250 g left"));
  }

  // H3
  @Test
  @TestSecurity(
      user = "stock-race-quote-undone",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-race-quote-undone")})
  void anAcceptanceThatWaitedForARemovalThatFailedGoesThrough() throws Exception {
    var s = shop("stock-race-quote-undone", "10");
    acceptingEight(s, removingFive(s), false).then().statusCode(201).body("number", is(1));
  }

  /** Receives 5 of the 250 g Tocino that ended yesterday, in a receipt not committed yet. */
  private static BlockedRequest.Held receivingFiveExpired(StockShop s) {
    return c -> {
      hold(c, s.small());
      StockShop.lot(c, s.small(), "B7", "2027-02-13", "5");
    };
  }

  // Plan PI12, AV5. What is expired is read under the levels, as what is on hand is.
  @Test
  void aPlacementThatWaitedForAReceiptOfExpiredGoodsDoesNotCountThem() throws Exception {
    var s = shop("stock-race-expired", "10");
    clock.pin(manila("2027-02-14T10:00:00"));
    refused(
        BlockedRequest.whileHeld(
            source,
            receivingFiveExpired(s),
            true,
            () -> place(s.rosaToken(), by(s.smallPack(), "11"))),
        Map.of("lines[0].quantity", "Only 10 Pack of Tocino 250 g left"));
  }

  // Plan PI12, AV5
  @Test
  @TestSecurity(
      user = "stock-race-quote-expired",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-race-quote-expired")})
  void anAcceptanceThatWaitedForAReceiptOfExpiredGoodsDoesNotCountThem() throws Exception {
    var s = shop("stock-race-quote-expired", "7");
    clock.pin(manila("2027-02-14T10:00:00"));
    refused(
        acceptingEight(s, receivingFiveExpired(s), true),
        Map.of("lines[0].quantity", "Only 7 Pack of Tocino 250 g left"));
  }

  // H5. An acceptance holds no product: it learns that the product is tracked under the levels.
  @Test
  @TestSecurity(
      user = "stock-race-quote-start",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-race-quote-start")})
  void anAcceptanceThatWaitedForAStartIsHeldToItsCount() throws Exception {
    StockShop s;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "stock-race-quote-start");
    }
    refused(
        acceptingEight(s, StockConcurrencyTest.starting(s.tocino(), s.small(), "5"), true),
        Map.of("lines[0].quantity", "Only 5 Pack of Tocino 250 g left"));
  }

  // H4
  @Test
  void aPlacementThatWaitedForAStartIsHeldToItsCount() throws Exception {
    StockShop s;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "stock-race-start");
    }
    refused(
        BlockedRequest.whileHeld(
            source,
            StockConcurrencyTest.starting(s.tocino(), s.small(), "5"),
            true,
            () -> place(s.rosaToken(), by(s.smallPack(), "8"))),
        Map.of("lines[0].quantity", "Only 5 Pack of Tocino 250 g left"));
  }

  /** Delivers a confirmed order for 6 of the 250 g Tocino, in a delivery not committed yet. */
  private static BlockedRequest.Held deliveringSix(StockShop s, long order) {
    return c -> {
      TestSql.one(c, "SELECT id FROM sales_order WHERE id = ? FOR NO KEY UPDATE", order);
      hold(c, s.small());
      TestSql.execute(
          c, "UPDATE stock_level SET on_hand = on_hand - 6 WHERE variant_id = ?", s.small());
      TestSql.execute(
          c,
          "UPDATE sales_order SET status = 'delivered', delivered_at = now() WHERE id = ?",
          order);
    };
  }

  /** Order 1 of the shop, confirmed: Rosa's, for 6 of the 250 g Tocino. */
  private long confirmedSix(StockShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      long order = s.order(c, "confirmed", line(s.smallPack(), "6"));
      TestSql.execute(c, "UPDATE business SET next_order_number = 2 WHERE id = ?", s.tenant());
      return order;
    }
  }

  // T17. What open orders hold is read after the levels: a delivery is not subtracted twice.
  @Test
  void aPlacementThatWaitedForADeliveryDoesNotCountTheDeliveredOrderAgain() throws Exception {
    var s = shop("stock-race-delivered", "10");
    BlockedRequest.whileHeld(
            source,
            deliveringSix(s, confirmedSix(s)),
            true,
            () -> place(s.benToken(), by(s.smallPack(), "4")))
        .then()
        .statusCode(201)
        .body("number", is(2));
  }

  // T17
  @Test
  @TestSecurity(
      user = "stock-race-quote-delivered",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-race-quote-delivered")})
  void anAcceptanceThatWaitedForADeliveryDoesNotCountTheDeliveredOrderAgain() throws Exception {
    var s = shop("stock-race-quote-delivered", "10");
    long quote = StockQuoteApiTest.sent(s, by(s.smallPack(), "4"));
    BlockedRequest.whileHeld(
            source,
            deliveringSix(s, confirmedSix(s)),
            true,
            () -> StockQuoteApiTest.accept(s.rosaToken(), quote))
        .then()
        .statusCode(201)
        .body("number", is(2));
  }

  /** The order of a request that waits for the 250 g's level until just past the cut-off. */
  private void isPlacedAfterTheCutoffItWaitedPast(StockShop s, Supplier<Response> request)
      throws Exception {
    Instant after = manila("2026-11-16T16:00:00.1");
    var order =
        BlockedRequest.whileLocked(
                source,
                clock,
                LEVEL,
                s.small(),
                manila("2026-11-16T15:59:59.9"),
                after,
                request)
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();
    assertEquals(after.toString(), order.getString("placedAt"));
    assertEquals("2026-11-18", order.getString("deliveryDate"));
  }

  // The levels are the last locks, and the clock is read after them.
  @Test
  void aPlacementThatWaitsForStockPastTheCutoffGetsTheLaterDeliveryDateAndTime()
      throws Exception {
    var s = shop("stock-clock-place", "10");
    isPlacedAfterTheCutoffItWaitedPast(s, () -> place(s.rosaToken(), by(s.smallPack(), "8")));
  }

  @Test
  @TestSecurity(
      user = "stock-clock-quote",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-clock-quote")})
  void anAcceptanceThatWaitsForStockPastTheCutoffGetsTheLaterDeliveryDateAndTime()
      throws Exception {
    var s = shop("stock-clock-quote", "10");
    long quote = StockQuoteApiTest.sent(s, by(s.smallPack(), "8"));
    isPlacedAfterTheCutoffItWaitedPast(s, () -> StockQuoteApiTest.accept(s.rosaToken(), quote));
  }

  /** A shop with plenty of both sizes of Tocino, tracked. */
  private StockShop plenty(String subject) throws SQLException {
    var s = shop(subject, "100");
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.large(), "100");
    }
    return s;
  }

  /**
   * The 500 g and then the 250 g: the Case is the newest selling unit, so priced lines, which are
   * by selling unit, name the level of the higher id first.
   */
  private static String[] descending(StockShop s) {
    return new String[] {by(s.largePack(), "1"), by(s.smallCase(), "1")};
  }

  /** The request that waits for the level of the higher id, and holds that of the lower. */
  private Response waitingWithTheLowerLevel(StockShop s, Supplier<Response> request)
      throws Exception {
    return BlockedRequest.whileHeldByAll(
            source,
            c -> hold(c, s.large()),
            holder ->
                assertEquals(
                    List.of(),
                    TestSql.rows(
                        holder,
                        "SELECT id FROM stock_level WHERE variant_id = ?"
                            + " FOR NO KEY UPDATE SKIP LOCKED",
                        s.small()),
                    "it waits without the level of the lower id"),
            true,
            List.of(request))
        .getFirst();
  }

  // H6a
  @Test
  void aPlacementHoldsTheLevelsByAscendingIdWhateverTheOrderOfItsLines() throws Exception {
    var s = plenty("stock-order-place");
    waitingWithTheLowerLevel(s, () -> place(s.rosaToken(), descending(s)))
        .then()
        .statusCode(201);
  }

  // H6b
  @Test
  @TestSecurity(
      user = "stock-order-quote",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-order-quote")})
  void anAcceptanceHoldsTheLevelsByAscendingIdWhateverTheOrderOfItsLines() throws Exception {
    var s = plenty("stock-order-quote");
    long quote = StockQuoteApiTest.sent(s, descending(s));
    waitingWithTheLowerLevel(s, () -> StockQuoteApiTest.accept(s.rosaToken(), quote))
        .then()
        .statusCode(201);
  }

  // H6c
  @Test
  @TestSecurity(
      user = "stock-order-pair",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-order-pair")})
  void aPlacementAndADeliveryOfTheSameVariantsDoNotDeadlock() throws Exception {
    var s = plenty("stock-order-pair");
    long order;
    try (Connection c = source.getConnection()) {
      order = s.order(c, "confirmed", line(s.smallPack(), "2"), line(s.largePack(), "3"));
      TestSql.execute(c, "UPDATE business SET next_order_number = 2 WHERE id = ?", s.tenant());
    }
    var answers =
        BlockedRequest.whileChained(
            source,
            c -> hold(c, s.large()),
            () -> place(s.rosaToken(), descending(s)),
            () -> StockApi.onOrder(order, "deliver"));
    assertEquals(List.of(201, 200), answers.stream().map(Response::statusCode).toList());
    assertEquals(
        List.of("250 g 98 24 74", "500 g 97 1 96"),
        StockApi.figures(StockApi.ofProduct(s.tocino())));
  }

  /**
   * The real start holds the product and waits for the acceptance's level. The acceptance then
   * inserts order lines, whose foreign key takes a key-share lock on the product: it would wait
   * for a start that held the product with FOR UPDATE.
   */
  @Test
  @TestSecurity(
      user = "stock-order-start",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-order-start")})
  void anAcceptanceAndAStartOfItsProductDoNotDeadlock() throws Exception {
    StockShop s;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "stock-order-start");
    }
    long quote = StockQuoteApiTest.sent(s, by(s.smallPack(), "2"), by(s.largePack(), "3"));
    var answers =
        BlockedRequest.whileChained(
            source,
            c -> hold(c, s.large()),
            () -> StockQuoteApiTest.accept(s.rosaToken(), quote),
            () ->
                StockApi.start(
                    s.tocino(), opening(s.small(), "10", "2"), opening(s.large(), "10", "3")));
    assertEquals(List.of(201, 200), answers.stream().map(Response::statusCode).toList());
    assertEquals(
        List.of("250 g 10 2 8", "500 g 10 3 7"),
        StockApi.figures(StockApi.ofProduct(s.tocino())));
  }
}
