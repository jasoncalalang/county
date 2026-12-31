package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.TransferApi.line;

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
import org.junit.jupiter.api.Test;

/** A transfer beside whatever else moves the same stock, on real locks (plan PI15, C-K1 to C-K5). */
@QuarkusTest
class TransferConcurrencyTest {
  @Inject AgroalDataSource source;

  /** A shop with 12 of each tocino at its first branch and as many at Cebu. */
  private record Two(StockShop shop, long main, long cebu) {
    /** What is on hand of the small one, then of the large, at Main and at Cebu. */
    String onHand(Connection c) throws SQLException {
      return BranchFixtures.onHand(c, main, shop.small())
          + " "
          + BranchFixtures.onHand(c, cebu, shop.small())
          + ", "
          + BranchFixtures.onHand(c, main, shop.large())
          + " "
          + BranchFixtures.onHand(c, cebu, shop.large());
    }
  }

  private Two two(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = StockShop.make(c, subject);
      long main = BranchFixtures.first(c, s.tenant());
      long cebu = BranchFixtures.cebu(c, s.tenant());
      for (long branch : new long[] {main, cebu})
        for (long variant : new long[] {s.small(), s.large()})
          BranchFixtures.stock(c, branch, variant, "12");
      return new Two(s, main, cebu);
    }
  }

  private static BlockedRequest.Held holding(long branch, long variant) {
    return holder ->
        TestSql.rows(
            holder,
            "SELECT id FROM stock_level WHERE id = ? FOR UPDATE",
            BranchFixtures.level(holder, branch, variant));
  }

  /** Whoever waits for a level must not have one of a higher id yet. */
  private static void noneHigher(Connection holder, long tenant, long level) throws SQLException {
    String higher = "SELECT id FROM stock_level WHERE tenant_id = ? AND id > ?";
    assertEquals(
        TestSql.rows(holder, higher, tenant, level).size(),
        TestSql.rows(holder, higher + " FOR NO KEY UPDATE SKIP LOCKED", tenant, level).size(),
        "waits with a level of a higher id");
  }

  // C-K1
  @Test
  @TestSecurity(
      user = "transfer-opposite",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-opposite")})
  void twoTransfersInOppositeDirectionsAreBothMade() throws Exception {
    var two = two("transfer-opposite");
    var s = two.shop();
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            holding(two.main(), s.small()),
            holder ->
                noneHigher(
                    holder,
                    s.tenant(),
                    BranchFixtures.level(holder, two.main(), s.small())),
            true,
            List.of(
                () ->
                    TransferApi.send(
                        two.main(), two.cebu(), line(s.small(), "5"), line(s.large(), "1")),
                () ->
                    TransferApi.send(
                        two.cebu(), two.main(), line(s.large(), "4"), line(s.small(), "2"))));
    assertEquals(List.of(201, 201), answers.stream().map(Response::statusCode).toList());
    try (Connection c = source.getConnection()) {
      assertEquals("9 15, 15 9", two.onHand(c));
    }
  }

  // C-K2
  @Test
  @TestSecurity(
      user = "transfer-delivery",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-delivery")})
  void aTransferOfWhatADeliveryTookIsRefusedForWhatItLeft() throws Exception {
    var two = two("transfer-delivery");
    long small = two.shop().small();
    var answer =
        BlockedRequest.whileHeld(
            source,
            BranchConcurrencyTest.level(two.main(), small, "7"),
            true,
            () -> TransferApi.send(two.main(), two.cebu(), line(small, "12")));
    assertEquals(422, answer.statusCode());
    assertEquals(
        "Only 7 on hand: count the stock instead", answer.path("errors.'lines[0].quantity'"));
    try (Connection c = source.getConnection()) {
      assertEquals("7 12, 12 12", two.onHand(c));
    }
  }

  // C-K3
  @Test
  @TestSecurity(
      user = "transfer-tracking",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-tracking")})
  void aTransferOfAProductThatStopsBeingTrackedWaitsAndIsRefused() throws Exception {
    var two = two("transfer-tracking");
    var s = two.shop();
    var answer =
        BlockedRequest.whileHeld(
            source,
            holder -> {
              TestSql.rows(holder, "SELECT id FROM product WHERE id = ? FOR UPDATE", s.tocino());
              TestSql.execute(
                  holder, "UPDATE product SET stock_tracked = false WHERE id = ?", s.tocino());
            },
            true,
            () -> TransferApi.send(two.main(), two.cebu(), line(s.small(), "5")));
    assertEquals(
        "409 Stock is not tracked for this product", BranchConcurrencyTest.said(answer));
    try (Connection c = source.getConnection()) {
      assertEquals("12 12, 12 12", two.onHand(c));
    }
  }

  // C-K5
  @Test
  @TestSecurity(
      user = "transfer-into-closing",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-into-closing")})
  void aTransferIntoABranchThatIsClosingWaitsAndIsRefused() throws Exception {
    var two = two("transfer-into-closing");
    refusedAsItCloses(two, two.cebu(), two.main(), two.cebu());
  }

  // C-K5
  @Test
  @TestSecurity(
      user = "transfer-out-closing",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-out-closing")})
  void aTransferOutOfABranchThatIsClosingWaitsAndIsRefused() throws Exception {
    var two = two("transfer-out-closing");
    refusedAsItCloses(two, two.cebu(), two.cebu(), two.main());
  }

  /** Closes a branch whose level of what is sent is at 0, as a close asks. */
  private void refusedAsItCloses(Two two, long closing, long from, long to) throws Exception {
    var s = two.shop();
    List<Object> before;
    try (Connection c = source.getConnection()) {
      BranchFixtures.stock(c, closing, s.small(), "0");
      before = TransferApi.stored(c, s);
    }
    var answer =
        BlockedRequest.whileHeld(
            source,
            BranchConcurrencyTest.closing(s.tenant(), closing),
            true,
            () -> TransferApi.send(from, to, line(s.small(), "5")));
    assertEquals("409 This branch is closed", BranchConcurrencyTest.said(answer));
    try (Connection c = source.getConnection()) {
      assertEquals(before, TransferApi.stored(c, s));
    }
  }

  // C-K5
  @Test
  @TestSecurity(
      user = "transfer-then-close",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-then-close")})
  void aCloseWaitsForATransferIntoTheBranchAndThenSeesItsGoods() throws Exception {
    var two = two("transfer-then-close");
    var s = two.shop();
    try (Connection c = source.getConnection()) {
      for (long variant : new long[] {s.small(), s.large()})
        BranchFixtures.stock(c, two.cebu(), variant, "0");
    }
    var answers =
        BlockedRequest.whileChained(
            source,
            holding(two.cebu(), s.small()),
            () -> TransferApi.send(two.main(), two.cebu(), line(s.small(), "5")),
            () -> BranchApi.close(two.cebu()));
    assertEquals(201, answers.get(0).statusCode());
    assertEquals(
        "409 This branch still has stock: bring every count and every lot to 0 first",
        BranchConcurrencyTest.said(answers.get(1)));
  }
}
