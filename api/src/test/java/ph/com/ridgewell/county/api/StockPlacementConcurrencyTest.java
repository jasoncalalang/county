package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.by;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.place;
import static ph.com.ridgewell.county.api.StockPlacementApiTest.refused;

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
import java.util.Map;
import org.junit.jupiter.api.Test;

/** An order that is placed while the stock it needs is moving, on real locks (plan PI11, H1 to H6). */
@QuarkusTest
class StockPlacementConcurrencyTest {
  @Inject AgroalDataSource source;

  /** A shop with this much of the 250 g Tocino, tracked. */
  private StockShop shop(String subject, String onHand) throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = StockShop.make(c, subject);
      StockShop.track(c, s.small(), onHand);
      return s;
    }
  }

  private static void hold(Connection c, long variant) throws SQLException {
    TestSql.one(c, "SELECT id FROM stock_level WHERE variant_id = ? FOR NO KEY UPDATE", variant);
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
        source, work, commit, () -> StockQuoteApiTest.accept(s, quote));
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
}
