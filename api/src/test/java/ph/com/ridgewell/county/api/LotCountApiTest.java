package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.LotApi.count;
import static ph.com.ridgewell.county.api.StockApi.counted;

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

/** One lot counted, against what was shown as in it (plan PI12, C1 to C4). */
@QuarkusTest
class LotCountApiTest {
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

  /** A shop with 4 of the 250 g in no lot, 10 in one lot and 6 in another. */
  private record Lots(StockShop shop, long lot, long other) {}

  private Lots shop(String ownerSubject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var shop = StockShop.make(c, ownerSubject);
      StockShop.track(c, shop.small(), "4");
      StockShop.lots(c, shop.tocino());
      return new Lots(
          shop,
          StockShop.lot(c, shop.small(), "A1", "2027-02-20", "10"),
          StockShop.lot(c, shop.small(), "B7", "2027-02-21", "6"));
    }
  }

  private List<Object> stored(Lots of) throws SQLException {
    try (Connection c = source.getConnection()) {
      return of.shop().stored(c);
    }
  }

  // C1
  @Test
  @TestSecurity(
      user = "lot-count",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-count")})
  void aCountOfALotChangesItAndTheLevelBySoMuchAndNoOtherLot() throws SQLException {
    var s = shop("lot-count");
    count(s.lot(), counted("8", "10", " Freezer 2 ", UUID.randomUUID()))
        .then()
        .statusCode(201)
        .body("level.id", is((int) s.shop().small()))
        .body("level.onHand", is(18))
        .body("level.withoutLot", is(4))
        .body("lot.id", is((int) s.lot()))
        .body("lot.onHand", is(8))
        .body("movement.reason", is("count"))
        .body("movement.change", is(-2))
        .body("movement.onHandAfter", is(18))
        .body("movement.note", is("Freezer 2"))
        .body("movement.lotCode", is("A1"));
    count(s.lot(), "8", "8.000").then().statusCode(201).body("movement.change", is(0));
    count(s.lot(), "11", "8").then().statusCode(201).body("level.onHand", is(21));
    assertEquals(
        List.of("A1 2027-02-20 11", "B7 2027-02-21 6"), LotApi.lots(s.shop().small()));
  }

  // C2
  @Test
  @TestSecurity(
      user = "lot-count-stale",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-count-stale")})
  void aCountAgainstAnotherFigureThanTheLotHoldsIsRefusedWithTheFigureNow()
      throws SQLException {
    var s = shop("lot-count-stale");
    LotApi.remove(s.lot(), "lost", "3").then().statusCode(201);
    var before = stored(s);
    count(s.lot(), "9", "10")
        .then()
        .statusCode(409)
        .body("detail", is("This lot now holds 7"));
    assertEquals(before, stored(s));
    count(s.lot(), "9", "7").then().statusCode(201).body("lot.onHand", is(9));
  }

  // C3
  @Test
  @TestSecurity(
      user = "lot-count-again",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-count-again")})
  void aSpentKeyAnswersOnlyTheRequestThatWroteIt() throws SQLException {
    var s = shop("lot-count-again");
    LotApi.remove(s.other(), "lost", "1").then().statusCode(201);
    var key = UUID.randomUUID();
    String first = counted("8", "10", "Freezer 2", key);
    int movement = count(s.lot(), first).then().statusCode(201).extract().path("movement.id");
    LotApi.remove(s.lot(), "lost", "3").then().statusCode(201);
    var before = stored(s);
    count(s.lot(), first)
        .then()
        .statusCode(200)
        .body("movement.id", is(movement))
        .body("movement.change", is(-2))
        .body("lot.onHand", is(5));
    for (Response other :
        List.of(
            count(s.lot(), counted("9", "10", "Freezer 2", key)),
            count(s.lot(), counted("9", "11", "Freezer 2", key)),
            count(s.lot(), counted("8", "10", null, key)),
            count(s.other(), first),
            StockApi.count(s.shop().small(), counted("17", "17", "Freezer 2", key)),
            LotApi.remove(s.lot(), StockApi.adjustment("lost", "2", "Freezer 2", key))))
      other
          .then()
          .statusCode(409)
          .body("detail", is("Idempotency key already used"))
          .body(not(containsString("Freezer")));
    assertEquals(before, stored(s));
  }

  private static void refused(Response response, String field, String message) {
    response
        .then()
        .statusCode(422)
        .body("errors.keySet()", contains(field))
        .body("errors.'" + field + "'", message == null ? notNullValue() : is(message));
  }

  // C4
  @Test
  @TestSecurity(
      user = "lot-count-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-count-refused")})
  void eachFieldIsRefusedOutOfItsBoundsAndNothingIsWritten() throws SQLException {
    var s = shop("lot-count-refused");
    var before = stored(s);
    String key = ",\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}";
    String[][] counts = {
      {"null", null},
      {"-1", "Use 0 or more"},
      {"1.5", "Use a whole number"},
      {"1.0001", "Use up to 3 decimal places"},
      {"10000000", "Use at most 9999999.999"}
    };
    for (String[] row : counts) refused(count(s.lot(), row[0], "10"), "counted", row[1]);
    for (String shown : List.of("null", "-1", "10.0001", "100000000000", "1e400"))
      refused(count(s.lot(), "9", shown), "expectedOnHand", null);
    refused(count(s.lot(), "{\"counted\":9" + key), "expectedOnHand", null);
    refused(count(s.lot(), "{\"expectedOnHand\":10" + key), "counted", null);
    String note = "Kept for Ramon".repeat(20).substring(0, 201);
    var tooLong = count(s.lot(), counted("9", "10", note, UUID.randomUUID()));
    refused(tooLong, "note", null);
    assertFalse(tooLong.asString().contains("Ramon"), "the answer repeats the note");
    refused(count(s.lot(), "{\"counted\":9,\"expectedOnHand\":10}"), "idempotencyKey", null);
    assertEquals(before, stored(s));

    count(s.lot(), "0", "10").then().statusCode(201).body("lot.onHand", is(0));
  }

  // C4: what a lot is counted at is on hand too, which has the same most.
  @Test
  @TestSecurity(
      user = "lot-count-most",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-count-most")})
  void aCountMayTakeTheLevelAboveWhatIsTyped() throws SQLException {
    var s = shop("lot-count-most");
    count(s.lot(), "9999999", "10")
        .then()
        .statusCode(201)
        .body("level.onHand", is(10000009))
        .body("lot.onHand", is(9999999));
  }

  @Test
  @TestSecurity(
      user = "lot-count-off",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-count-off")})
  void aLotIsNotCountedWhileLotsAreNotTracked() throws SQLException {
    var s = shop("lot-count-off");
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c, "UPDATE product SET lots_tracked = false WHERE id = ?", s.shop().tocino());
    }
    count(s.lot(), "9", "10")
        .then()
        .statusCode(409)
        .body("detail", is("Lots are not tracked for this product"));
  }

  // G5
  @Test
  @TestSecurity(
      user = "lot-count-fifty",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-count-fifty")})
  void anEmptyLotIsCountedAboveNothingOnlyBelowFiftyWithStock() throws SQLException {
    StockShop s;
    long empty;
    long first;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "lot-count-fifty");
      StockShop.track(c, s.small(), "0");
      StockShop.lots(c, s.tocino());
      empty = StockShop.lot(c, s.small(), "Empty", null, "0");
      first = StockShop.fiftyLots(c, s.small());
    }
    count(empty, "5", "0")
        .then()
        .statusCode(409)
        .body("detail", is("This variant already has 50 lots with stock"));
    count(empty, "0", "0").then().statusCode(201);
    count(first, "2", "1").then().statusCode(201);
    count(first, "0", "2").then().statusCode(201);
    count(empty, "5", "0").then().statusCode(201).body("lot.onHand", is(5));
  }
}
