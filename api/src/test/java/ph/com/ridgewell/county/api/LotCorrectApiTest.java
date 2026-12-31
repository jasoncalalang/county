package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.LotApi.correct;
import static ph.com.ridgewell.county.api.StockApi.onOrder;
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
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** The owner corrects what was typed off the pack (plan PI12, U1 to U4). */
@QuarkusTest
class LotCorrectApiTest {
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

  /** A shop that tracks tocino by lot, with none of it on hand. */
  private StockShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var shop = StockShop.make(c, subject);
      StockShop.track(c, shop.small(), "0");
      StockShop.lots(c, shop.tocino());
      return shop;
    }
  }

  private long lot(long variant, String code, String expiresOn, String onHand)
      throws SQLException {
    try (Connection c = source.getConnection()) {
      return StockShop.lot(c, variant, code, expiresOn, onHand);
    }
  }

  private List<Object> stored(StockShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return s.stored(c);
    }
  }

  private static long received(long variant, String code, String expiresOn, String quantity) {
    return LotApi.receive(variant, "received", quantity, code, expiresOn)
        .then()
        .statusCode(201)
        .extract()
        .jsonPath()
        .getLong("lot.id");
  }

  // U1
  @Test
  @TestSecurity(
      user = "lot-correct",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-correct")})
  void aLotTakesTheRightCodeAndDateAndKeepsWhatItHoldsAndWhatMovedIt() throws SQLException {
    var s = shop("lot-correct");
    long lot = received(s.small(), "A1", "2028-02-14", "6");
    received(s.small(), "B7", "2028-02-14", "4");
    LotApi.remove(lot, "lost", "1").then().statusCode(201);
    correct(lot, "A1", "2027-02-14")
        .then()
        .statusCode(200)
        .body("id", is((int) lot))
        .body("variantId", is((int) s.small()))
        .body("code", is("A1"))
        .body("expiresOn", is("2027-02-14"))
        .body("onHand", is(5))
        .body("expired", is(false))
        .body("daysLeft", is(0))
        .body("size()", is(8));
    assertEquals(List.of("A1 2027-02-14 5", "B7 2028-02-14 4"), LotApi.lots(s.small()));
    LotApi.movements(lot, "")
        .then()
        .body("items.reason", contains("lost", "received"))
        .body("items.lotExpiresOn", contains("2027-02-14", "2027-02-14"));
    // Its own code in another case is no other lot's, and what is typed around it is left out.
    correct(lot, " a1 ", "2027-02-14").then().statusCode(200).body("code", is("a1"));
    correct(lot, "A2", null)
        .then()
        .statusCode(200)
        .body("code", is("A2"))
        .body("expiresOn", nullValue())
        .body("daysLeft", nullValue());
    correct(lot, null, "2027-02-20").then().statusCode(200).body("code", is(""));
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("received 6 6", "received 4 10", "lost -1 9"),
          StockShop.movements(c, s.small()));
    }
  }

  // U2
  @Test
  @TestSecurity(
      user = "lot-correct-other",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-correct-other")})
  void theCodeAndDateOfAnotherLotOfTheVariantAreRefusedAndNothingMerges() throws SQLException {
    var s = shop("lot-correct-other");
    long lot = lot(s.small(), "A1", "2027-02-20", "6");
    lot(s.small(), "B7", "2027-02-21", "4");
    lot(s.small(), "Empty", null, "0");
    lot(s.large(), "C9", "2027-02-22", "4");
    var before = stored(s);
    for (Response answer :
        List.of(
            correct(lot, "B7", "2027-02-21"),
            correct(lot, "b7", "2027-02-21"),
            correct(lot, "Empty", null)))
      answer.then().statusCode(409).body("detail", is("Another lot has this code and date"));
    assertEquals(before, stored(s));
    correct(lot, "B7", "2027-02-20").then().statusCode(200);
    correct(lot, "C9", "2027-02-22").then().statusCode(200);
    assertEquals(List.of("B7 2027-02-21 4", "C9 2027-02-22 6"), LotApi.lots(s.small()));
  }

  // U2: it corrects a record, and an emptied lot is still what a recall follows.
  @Test
  @TestSecurity(
      user = "lot-correct-any",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-correct-any")})
  void aLotIsCorrectedWhateverItHoldsAndWhateverIsStillTracked() throws SQLException {
    var s = shop("lot-correct-any");
    long empty = lot(s.small(), "Empty", null, "0");
    long lot = lot(s.small(), "A1", "2027-02-20", "6");
    correct(empty, "E1", null).then().statusCode(200).body("onHand", is(0));
    LotApi.stop(s.tocino()).then().statusCode(200);
    correct(lot, "A2", "2027-02-20").then().statusCode(200).body("code", is("A2"));
    StockApi.stop(s.tocino()).then().statusCode(200);
    List<String> moved;
    try (Connection c = source.getConnection()) {
      moved = StockShop.movements(c, s.small());
    }
    correct(lot, "A3", "2027-02-20").then().statusCode(200).body("code", is("A3"));
    try (Connection c = source.getConnection()) {
      assertEquals(moved, StockShop.movements(c, s.small()));
    }
  }

  // A key is compared with the lot as it is named now: no movement stores what was typed.
  @Test
  @TestSecurity(
      user = "lot-correct-again",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-correct-again")})
  void aReceiptOrASortSentAgainAfterItsLotWasCorrectedIsRefusedAndNothingIsWritten()
      throws SQLException {
    var s = shop("lot-correct-again");
    String receipt =
        LotApi.receipt("received", "5", "A1", "2027-02-20", null, UUID.randomUUID());
    long received =
        LotApi.receive(s.small(), receipt)
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("lot.id");
    correct(received, "A1", "2028-02-20").then().statusCode(200);
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.small(), "8");
    }
    String sort = LotApi.sorting("3", "B7", "2027-02-20", null, UUID.randomUUID());
    long sorted =
        LotApi.sort(s.small(), sort)
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("lot.id");
    correct(sorted, "B8", "2027-02-20").then().statusCode(200);
    var before = stored(s);
    for (Response again : List.of(LotApi.receive(s.small(), receipt), LotApi.sort(s.small(), sort)))
      again.then().statusCode(409).body("detail", is("Idempotency key already used"));
    assertEquals(before, stored(s));
  }

  private static void refused(Response response, String field, String message) {
    response
        .then()
        .statusCode(422)
        .body("errors.keySet()", contains(field))
        .body("errors.'" + field + "'", message == null ? notNullValue() : is(message));
  }

  // U3
  @Test
  @TestSecurity(
      user = "lot-correct-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-correct-refused")})
  void eachFieldIsRefusedOutOfItsBoundsAndNothingIsWritten() throws SQLException {
    var s = shop("lot-correct-refused");
    long lot = lot(s.small(), "A1", "2027-02-20", "6");
    var before = stored(s);
    for (String none : new String[] {null, "", "   ", "\\u00a0", "\\u200b"})
      refused(correct(lot, none, null), "code", "Give a lot code or an expiry date");
    var long41 = correct(lot, "Ramon".repeat(9).substring(0, 41), null);
    refused(long41, "code", null);
    assertFalse(long41.asString().contains("Ramon"), "the answer repeats the code");
    for (String date : List.of("2027-02-30", "2027-2-5", "20/02/2027", "+12027-02-20", "soon", ""))
      refused(correct(lot, "A1", date), "expiresOn", null);
    refused(LotApi.correct(lot, "{\"code\":\"A1\",\"expiresOn\":20270220}"), "expiresOn", null);
    for (String date : List.of("1999-12-31", "2037-02-15", "2072-02-14"))
      refused(correct(lot, "A1", date), "expiresOn", "Check the year");
    assertEquals(before, stored(s));
    correct(lot, "x".repeat(40), "2037-02-14").then().statusCode(200);
  }

  // U4
  @Test
  @TestSecurity(
      user = "lot-correct-expired",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-correct-expired")})
  void aLotCorrectedToYesterdayIsExpiredAtOnce() throws SQLException {
    var s = shop("lot-correct-expired");
    long lot = lot(s.small(), "A1", "2028-02-13", "6");
    long order;
    try (Connection c = source.getConnection()) {
      StockShop.lot(c, s.small(), "B7", "2028-02-20", "4");
      order = s.order(c, "confirmed", line(s.smallPack(), "3"));
    }
    StockApi.ofProduct(s.tocino()).then().body("variants.available", contains(7, 0));
    correct(lot, "A1", "2027-02-13")
        .then()
        .statusCode(200)
        .body("expired", is(true))
        .body("daysLeft", is(-1));
    StockApi.ofProduct(s.tocino())
        .then()
        .body("variants.expired", contains(6, 0))
        .body("variants.available", contains(1, 0));
    onOrder(order, "deliver").then().statusCode(200);
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("B7 -3 7"), StockShop.deliveredOf(c, order));
    }
  }
}
