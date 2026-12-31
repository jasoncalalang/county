package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.PurchaseApi.came;
import static ph.com.ridgewell.county.api.PurchaseApi.inLot;
import static ph.com.ridgewell.county.api.PurchaseApi.receipt;
import static ph.com.ridgewell.county.api.PurchaseApi.receive;
import static ph.com.ridgewell.county.api.PurchaseApi.with;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** Which lot what came of a supplier enters (plan PI14, C5 and C13). */
@QuarkusTest
class ReceivingLotApiTest {
  /** The Manila date of the pinned clock, at an hour when it is still the day before in UTC. */
  private static final LocalDate TODAY = LocalDate.of(2027, 1, 5);

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @BeforeEach
  void pinTheClock() {
    clock.pin(manila(TODAY + "T07:00:00"));
  }

  @AfterEach
  void releaseTheClock() {
    clock.release();
  }

  /** 480 Pack of Tocino with lots to come, 10 Kilo of Flour without, and 10 Kilo not tracked. */
  private record Shop(PurchaseShop s, long order, long tocino, long flour, long untracked) {
    long small() {
      return s.shop().small();
    }
  }

  private Shop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = PurchaseShop.make(c, subject);
      StockShop.track(c, s.shop().small(), "0");
      StockShop.lots(c, s.shop().tocino());
      StockShop.track(c, s.flour().variant(), "0");
      long order = PurchaseFixtures.empty(c, s.tenant(), s.supplier(), "ordered");
      return new Shop(
          s,
          order,
          PurchaseFixtures.line(c, order, s.shop().small(), s.crate(), 24, "20"),
          PurchaseFixtures.line(c, order, s.flour().variant(), s.kilo(), 1, "10"),
          PurchaseFixtures.line(c, order, s.shop().loose(), s.kilo(), 1, "10"));
    }
  }

  private List<Object> stored(Shop shop) throws SQLException {
    try (Connection c = source.getConnection()) {
      return shop.s().stored(c);
    }
  }

  /** The lots of a variant, by id, as {@code "code expiry on-hand"}. */
  private List<String> lots(long variant) throws SQLException {
    return listed(
        "SELECT t.code || ' ' || coalesce(t.expires_on::text, 'none') || ' ' ||"
            + " trim_scale(t.on_hand) AS l FROM stock_lot t JOIN stock_level v ON v.id ="
            + " t.level_id WHERE v.variant_id = ? ORDER BY t.id",
        variant);
  }

  /** What receipts moved of a variant, in that order, as {@code "lot change on-hand-after"}. */
  private List<String> moved(long variant) throws SQLException {
    return listed(
        "SELECT coalesce(t.code, 'none') || ' ' || trim_scale(m.change) || ' ' ||"
            + " trim_scale(m.on_hand_after) AS l FROM stock_movement m JOIN purchase_receipt r ON"
            + " r.id = m.purchase_receipt_id LEFT JOIN stock_lot t ON t.id = m.lot_id WHERE"
            + " m.variant_id = ? ORDER BY m.id",
        variant);
  }

  private List<String> listed(String sql, long variant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.rows(c, sql, variant).stream().map(row -> (String) row.get("l")).toList();
    }
  }

  // C5
  @Test
  @TestSecurity(
      user = "receive-lots",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-lots")})
  void oneItemWithTwoExpiriesEntersTwoLots() throws SQLException {
    var p = shop("receive-lots");
    receive(
            p.order(),
            receipt(
                inLot(came(p.tocino(), "48", "0"), " A1\u00a0 ", "2027-02-01"),
                came(p.flour(), "4", "0"),
                inLot(came(p.tocino(), "24", "0"), null, "2027-03-01")))
        .then()
        .statusCode(201)
        .body("lines.received", contains(72, 4, 0))
        .body("receipts", hasSize(1))
        .body("receipts[0].lines.lotCode", contains("A1", "", ""))
        .body("receipts[0].lines.expiresOn", contains("2027-02-01", null, "2027-03-01"));
    assertEquals(List.of("A1 2027-02-01 48", " 2027-03-01 24"), lots(p.small()));
    assertEquals(List.of("A1 48 48", " 24 72"), moved(p.small()));
    assertEquals(List.of("none 4 4"), moved(p.s().flour().variant()));
    // The code in other case and the date are those of a lot there is; the code alone is not.
    receive(
            p.order(),
            receipt(
                inLot(came(p.tocino(), "2", "72"), "a1", "2027-02-01"),
                inLot(came(p.tocino(), "1", "72"), "A1", null)))
        .then()
        .statusCode(201)
        .body("receipts[1].lines.lotCode", contains("a1", "A1"));
    assertEquals(
        List.of("A1 2027-02-01 50", " 2027-03-01 24", "A1 none 1"), lots(p.small()));
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("level 0", "A1 0", " 0", "A1 0"), StockShop.outOfStep(c, p.small()));
    }
  }

  // C5
  @Test
  @TestSecurity(
      user = "receive-lots-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-lots-refused")})
  void aLotThatCannotBeIsRefusedOnTheFieldOfItsLine() throws SQLException {
    var p = shop("receive-lots-refused");
    var flour = came(p.flour(), "4", "0");
    var tocino = came(p.tocino(), "48", "0");
    var before = stored(p);
    var neither = Map.of("lines[1].lotCode", "Give a lot code or an expiry date");
    refused(p, receipt(flour, tocino), neither);
    refused(p, receipt(flour, inLot(tocino, " \u00a0 ", null)), neither);
    var year = Map.of("lines[1].expiresOn", "Check the year");
    refused(p, receipt(flour, inLot(tocino, "A1", "1999-12-31")), year);
    refused(p, receipt(flour, inLot(tocino, null, TODAY.plusYears(10).plusDays(1))), year);
    String none = "Lots are not tracked for this product";
    for (long line : new long[] {p.flour(), p.untracked()}) {
      var without = came(line, "4", "0");
      refused(p, receipt(inLot(without, "A1", null)), Map.of("lines[0].lotCode", none));
      refused(p, receipt(inLot(without, null, TODAY)), Map.of("lines[0].expiresOn", none));
      refused(
          p,
          receipt(inLot(without, "A1", TODAY)),
          Map.of("lines[0].lotCode", none, "lines[0].expiresOn", none));
    }
    receive(p.order(), receipt(flour, inLot(tocino, "x".repeat(41), null)))
        .then()
        .statusCode(422)
        .body("errors.keySet()", contains("lines[1].lotCode"));
    for (Object day : List.of("10000-01-01", "2027-02-30", "", 20270105))
      receive(p.order(), receipt(flour, inLot(tocino, "A1", day)))
          .then()
          .statusCode(422)
          .body("errors.keySet()", contains("lines[1].expiresOn"));
    receive(
            p.order(),
            receipt(inLot(tocino, "A1", TODAY), flour, inLot(tocino, " a1", TODAY)))
        .then()
        .statusCode(422)
        .body("errors.keySet()", contains("lines[2].lineId"));
    assertEquals(before, stored(p));
    receive(
            p.order(),
            receipt(
                with(with(flour, "lotCode", null), "expiresOn", null),
                inLot(tocino, "x".repeat(40), TODAY.plusYears(10)),
                inLot(tocino, null, "2000-01-01")))
        .then()
        .statusCode(201)
        .body("receipts[0].lines[0].lotCode", is(""))
        .body("receipts[0].lines[0].expiresOn", nullValue());
  }

  private static void refused(Shop p, Map<String, Object> body, Map<String, String> errors) {
    receive(p.order(), body).then().statusCode(422).body("errors", is(errors));
  }

  // C5
  @Test
  @TestSecurity(
      user = "receive-lots-again",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-lots-again")})
  void aReceiptSentAgainIsTheSameWhateverTheCaseOfItsLot() throws SQLException {
    var p = shop("receive-lots-again");
    var tocino = came(p.tocino(), "48", "0");
    var body = receipt(inLot(tocino, "A1b", "2027-02-01"));
    receive(p.order(), body).then().statusCode(201);
    var before = stored(p);
    receive(p.order(), with(body, "lines", List.of(inLot(tocino, " a1B ", "2027-02-01"))))
        .then()
        .statusCode(200)
        .body("receipts[0].lines.lotCode", contains("A1b"));
    for (var other :
        List.of(
            inLot(tocino, "A1c", "2027-02-01"),
            inLot(tocino, "A1b", "2027-02-02"),
            inLot(tocino, "A1b", null),
            inLot(tocino, null, "2027-02-01")))
      receive(p.order(), with(body, "lines", List.of(other)))
          .then()
          .statusCode(409)
          .body("detail", is("Idempotency key already used"));
    assertEquals(before, stored(p));
  }

  // C13
  @Test
  @TestSecurity(
      user = "receive-lots-fifty",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receive-lots-fifty")})
  void aFiftyFirstLotWithStockRefusesTheWholeReceiptAndOneOfTheFiftyTakesIt() throws SQLException {
    var p = shop("receive-lots-fifty");
    try (Connection c = source.getConnection()) {
      StockShop.fiftyLots(c, p.small());
    }
    var flour = came(p.flour(), "4", "0");
    var tocino = came(p.tocino(), "48", "0");
    var before = stored(p);
    for (var body :
        List.of(
            receipt(inLot(tocino, "L51", null)),
            receipt(flour, inLot(tocino, "L50", "2027-02-01"))))
      receive(p.order(), body)
          .then()
          .statusCode(409)
          .body("detail", is("This variant already has 50 lots with stock"));
    assertEquals(before, stored(p));
    receive(p.order(), receipt(flour, inLot(tocino, "L50", null)))
        .then()
        .statusCode(201)
        .body("lines.received", contains(48, 4, 0));
    assertEquals(List.of("L50 48 98"), moved(p.small()));
  }
}
