package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.PurchaseApi.came;
import static ph.com.ridgewell.county.api.PurchaseApi.cancelOrder;
import static ph.com.ridgewell.county.api.PurchaseApi.closeOrder;
import static ph.com.ridgewell.county.api.PurchaseApi.receipt;
import static ph.com.ridgewell.county.api.PurchaseApi.receive;
import static ph.com.ridgewell.county.api.PurchaseApi.toReceive;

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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** Goods received beside whatever else is done to the same (plan PI14, K5 to K9), on real locks. */
@QuarkusTest
class ReceivingConcurrencyTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseTheClock() {
    clock.release();
  }

  /** 10 Kilo of tracked Flour, ordered of a shop. */
  private record Flour(PurchaseShop s, long order, long line) {
    long variant() {
      return s.flour().variant();
    }
  }

  private Flour flour(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = PurchaseShop.make(c, subject);
      StockShop.track(c, s.flour().variant(), "0");
      long order =
          PurchaseFixtures.order(c, s.tenant(), s.supplier(), s.flour().variant(), "ordered");
      return new Flour(s, order, PurchaseFixtures.lineOf(c, order));
    }
  }

  private List<String> movements(long variant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return StockShop.movements(c, variant);
    }
  }

  /** The level of a variant, unless someone holds it. */
  private static List<?> free(Connection holder, long variant) throws SQLException {
    return TestSql.rows(
        holder,
        "SELECT id FROM stock_level WHERE variant_id = ? FOR NO KEY UPDATE SKIP LOCKED",
        variant);
  }

  // K5
  @Test
  @TestSecurity(
      user = "receive-lock-closed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-lock-closed")})
  void aReceiptWaitsForACloseHoldingNoLevelAndIsThenRefused() throws Exception {
    var f = flour("receive-lock-closed");
    BlockedRequest.whileHeldByAll(
            source,
            holder ->
                TestSql.execute(
                    holder,
                    "UPDATE purchase_order SET status = 'closed', closed_at = now(),"
                        + " closed_by_user_id = created_by_user_id WHERE id = ?",
                    f.order()),
            holder ->
                assertEquals(
                    1, free(holder, f.variant()).size(), "the receipt waits holding a level"),
            true,
            List.of(() -> receive(f.order(), receipt(came(f.line(), "4", "0")))))
        .getFirst()
        .then()
        .statusCode(409)
        .body("detail", is("This purchase order is now closed"));
    assertEquals(List.of(), movements(f.variant()));
    toReceive(f.order()).then().body("receipts", hasSize(0));
  }

  // K5
  @Test
  @TestSecurity(
      user = "receive-lock-close",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-lock-close")})
  void aCloseWaitsForAReceiptAndKeepsIt() throws Exception {
    var f = flour("receive-lock-close");
    var answers =
        BlockedRequest.whileChained(
            source,
            holder -> free(holder, f.variant()),
            () -> receive(f.order(), receipt(came(f.line(), "4", "0"))),
            () -> closeOrder(f.order()));
    answers.get(0).then().statusCode(201);
    answers.get(1).then().statusCode(200).body("status", is("closed"));
    assertEquals(List.of("received 4 4"), movements(f.variant()));
    toReceive(f.order())
        .then()
        .body("status", is("closed"))
        .body("lines.received", contains(4))
        .body("receipts", hasSize(1));
  }

  // K5, of a cancel
  @Test
  @TestSecurity(
      user = "receive-lock-cancel",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-lock-cancel")})
  void aCancelWaitsForAReceiptAndIsThenRefused() throws Exception {
    var f = flour("receive-lock-cancel");
    BlockedRequest.whileHeld(
            source,
            holder -> {
              TestSql.rows(
                  holder, "SELECT id FROM purchase_order WHERE id = ? FOR NO KEY UPDATE", f.order());
              PurchaseFixtures.receipt(
                  holder, f.line(), AuditRows.owner(holder, f.s().tenant()), "4");
            },
            true,
            () -> cancelOrder(f.order()))
        .then()
        .statusCode(409)
        .body("detail", is("Goods were received: close it instead"));
    toReceive(f.order()).then().body("status", is("ordered")).body("receipts", hasSize(1));
  }

  // K8
  @Test
  @TestSecurity(
      user = "receive-lock-stopped",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-lock-stopped")})
  void aReceiptWaitsForAStopOfTrackingAndThenMovesNoStock() throws Exception {
    var f = flour("receive-lock-stopped");
    BlockedRequest.whileHeldByAll(
            source,
            holder ->
                TestSql.execute(
                    holder,
                    "UPDATE product SET stock_tracked = false WHERE id = ?",
                    f.s().flour().product()),
            holder ->
                assertEquals(
                    1,
                    TestSql.rows(
                            holder,
                            "SELECT id FROM purchase_order WHERE id = ? FOR NO KEY UPDATE SKIP"
                                + " LOCKED",
                            f.order())
                        .size(),
                    "the receipt waits for a product holding the purchase order"),
            true,
            List.of(() -> receive(f.order(), receipt(came(f.line(), "4", "0")))))
        .getFirst()
        .then()
        .statusCode(201)
        .body("lines.received", contains(4))
        .body("lines.tracked", contains(false));
    assertEquals(List.of(), movements(f.variant()));
  }

  // K9
  @Test
  @TestSecurity(
      user = "receive-lock-two",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-lock-two")})
  void ofTwoReceiptsMadeOnTheSameFiguresTheSecondIsRefused() throws Exception {
    var f = flour("receive-lock-two");
    BlockedRequest.whileHeld(
            source,
            holder -> {
              TestSql.rows(
                  holder, "SELECT id FROM purchase_order WHERE id = ? FOR NO KEY UPDATE", f.order());
              PurchaseFixtures.receipt(
                  holder, f.line(), AuditRows.owner(holder, f.s().tenant()), "4");
            },
            true,
            () -> receive(f.order(), receipt(came(f.line(), "10", "0"))))
        .then()
        .statusCode(409)
        .body("detail", is("Goods were received meanwhile"));
    assertEquals(List.of(), movements(f.variant()));
    toReceive(f.order()).then().body("lines.received", contains(4)).body("receipts", hasSize(1));
  }

  // K6
  @Test
  @TestSecurity(
      user = "receive-lock-key",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-lock-key")})
  void oneReceiptSentTwiceAtOnceIsReceivedOnce() throws Exception {
    var f = flour("receive-lock-key");
    var body = receipt(came(f.line(), "4", "0"));
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            holder ->
                TestSql.rows(
                    holder,
                    "SELECT id FROM purchase_order WHERE id = ? FOR NO KEY UPDATE",
                    f.order()),
            true,
            List.of(() -> receive(f.order(), body), () -> receive(f.order(), body)));
    assertEquals(
        List.of(200, 201), answers.stream().map(Response::statusCode).sorted().toList());
    assertEquals(answers.get(0).asString(), answers.get(1).asString());
    assertEquals(List.of("received 4 4"), movements(f.variant()));
  }

  // K7
  @Test
  @TestSecurity(
      user = "receive-lock-levels",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-lock-levels")})
  void aReceiptTakesItsLevelsByAscendingIdWhateverTheOrderOfItsLines() throws Exception {
    PurchaseShop s;
    long order;
    long lower;
    long higher;
    try (Connection c = source.getConnection()) {
      s = PurchaseShop.make(c, "receive-lock-levels");
      StockShop.track(c, s.shop().small(), "0");
      StockShop.track(c, s.shop().large(), "0");
      order = PurchaseFixtures.empty(c, s.tenant(), s.supplier(), "ordered");
      lower = PurchaseFixtures.line(c, order, s.shop().small(), s.pack(), 1, "10");
      higher = PurchaseFixtures.line(c, order, s.shop().large(), s.pack(), 1, "10");
    }
    BlockedRequest.whileHeldByAll(
            source,
            holder -> free(holder, s.shop().small()),
            holder ->
                assertEquals(
                    1,
                    free(holder, s.shop().large()).size(),
                    "the receipt waits with the level of the higher id"),
            true,
            List.of(() -> receive(order, receipt(came(higher, "4", "0"), came(lower, "3", "0")))))
        .getFirst()
        .then()
        .statusCode(201);
    assertEquals(List.of("received 3 3"), movements(s.shop().small()));
    assertEquals(List.of("received 4 4"), movements(s.shop().large()));
  }

  // Decision 29
  @Test
  @TestSecurity(
      user = "receive-lock-clock",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-lock-clock")})
  void aReceiptThatWaitedPastMidnightIsOfTheTimeItGotItsLastLock() throws Exception {
    var f = flour("receive-lock-clock");
    BlockedRequest.whileLocked(
            source,
            clock,
            "SELECT id FROM stock_level WHERE variant_id = ? FOR NO KEY UPDATE",
            f.variant(),
            TestClock.manila("2027-01-05T10:00:00"),
            TestClock.manila("2027-01-06T10:00:00"),
            () -> receive(f.order(), receipt(came(f.line(), "4", "0"))))
        .then()
        .statusCode(201)
        .body("receipts.at", contains("2027-01-06T02:00:00Z"));
  }
}
