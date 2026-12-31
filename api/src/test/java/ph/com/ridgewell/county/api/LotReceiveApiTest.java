package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.LotApi.receipt;
import static ph.com.ridgewell.county.api.LotApi.receive;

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

/** Goods that come in into a lot (plan PI12, G1 to G6). */
@QuarkusTest
class LotReceiveApiTest {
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

  /**
   * A shop that tracks tocino and longganisa by lot, with 4 of the 250 g and 2.5 kg in no lot; puto
   * is not tracked.
   */
  private StockShop shop(String ownerSubject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var shop = StockShop.make(c, ownerSubject);
      StockShop.track(c, shop.small(), "4");
      StockShop.track(c, shop.loose(), "2.5");
      StockShop.lots(c, shop.tocino());
      StockShop.lots(c, shop.longganisa());
      return shop;
    }
  }

  private List<Object> stored(StockShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return s.stored(c);
    }
  }

  // G1
  @Test
  @TestSecurity(
      user = "lot-receive-staff",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-receive-staff")})
  void whatAStaffMemberReceivesIsInItsLotAndTheMovementNamesBoth() throws SQLException {
    var s = shop("lot-receive-staff-owner");
    try (Connection c = source.getConnection()) {
      long staff = TestOwners.addStaff(c, s.tenant(), "lot-receive-staff");
      TestSql.execute(c, "UPDATE app_user SET display_name = 'Ana' WHERE id = ?", staff);
      s.order(c, "placed", StockShop.line(s.smallPack(), "3"));
    }

    int lot =
        receive(
                s.small(),
                receipt("received", "10", "A1", "2027-02-20", " From the plant ", UUID.randomUUID()))
            .then()
            .statusCode(201)
            .body("level.id", is((int) s.small()))
            .body("level.onHand", is(14))
            .body("level.withoutLot", is(4))
            .body("level.committed", is(3))
            .body("level.available", is(11))
            .body("lot.variantId", is((int) s.small()))
            .body("lot.code", is("A1"))
            .body("lot.expiresOn", is("2027-02-20"))
            .body("lot.onHand", is(10))
            .body("lot.expired", is(false))
            .body("lot.daysLeft", is(6))
            .body("movement.at", is("2027-02-14T02:00:00Z"))
            .body("movement.reason", is("received"))
            .body("movement.change", is(10))
            .body("movement.onHandAfter", is(14))
            .body("movement.note", is("From the plant"))
            .body("movement.lotCode", is("A1"))
            .body("movement.lotExpiresOn", is("2027-02-20"))
            .body("movement.actorName", is("Ana"))
            .body("movement.actorRole", is("staff"))
            .extract()
            .path("lot.id");

    LotApi.list(s.small())
        .then()
        .statusCode(200)
        .body("items.id", contains(lot))
        .body("items.onHand", contains(10));
    StockApi.movements(s.small(), "")
        .then()
        .statusCode(200)
        .body("items.lotId", contains(lot))
        .body("items.change", contains(10));
    StockApi.ofProduct(s.tocino())
        .then()
        .body("variants.onHand", contains(14, 0))
        .body("variants.withoutLot", contains(4, 0));
  }

  // G2
  @Test
  @TestSecurity(
      user = "lot-receive-same",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-receive-same")})
  void oneCodeInAnyCaseAndOneDateIsOneLot() throws SQLException {
    var s = shop("lot-receive-same");
    int lot =
        receive(s.small(), "received", "10", "A1", "2027-02-20")
            .then()
            .statusCode(201)
            .extract()
            .path("lot.id");
    receive(s.small(), "received", "3", " a1 ", "2027-02-20")
        .then()
        .statusCode(201)
        .body("lot.id", is(lot))
        .body("lot.code", is("A1"))
        .body("lot.onHand", is(13));
    receive(s.small(), "returned", "2", "A1", "2027-02-20")
        .then()
        .statusCode(201)
        .body("lot.id", is(lot))
        .body("lot.onHand", is(15))
        .body("movement.reason", is("returned"));
    receive(s.small(), "received", "1", "A1", "2027-02-21").then().statusCode(201);
    receive(s.small(), "received", "5", "A1", null)
        .then()
        .statusCode(201)
        .body("lot.expiresOn", nullValue())
        .body("lot.daysLeft", nullValue());
    receive(s.small(), "received", "6", null, "2027-02-20")
        .then()
        .statusCode(201)
        .body("lot.code", is(""))
        .body("movement.lotCode", is(""));
    receive(s.small(), "received", "7", "  ", "2027-02-20")
        .then()
        .statusCode(201)
        .body("lot.onHand", is(13));
    receive(s.small(), "received", "1", "a1", null).then().statusCode(201).body("lot.onHand", is(6));
    receive(s.large(), "received", "9", "A1", "2027-02-20")
        .then()
        .statusCode(201)
        .body("lot.id", not(is(lot)))
        .body("lot.onHand", is(9));

    assertEquals(
        List.of("A1 2027-02-20 15", " 2027-02-20 13", "A1 2027-02-21 1", "A1 null 6"),
        LotApi.lots(s.small()));
    StockApi.ofProduct(s.tocino())
        .then()
        .body("variants.onHand", contains(39, 9))
        .body("variants.withoutLot", contains(4, 0));
  }

  /** The JSON escapes of a no-break space and of a zero-width space. */
  private static final List<String> UNSEEN = List.of("\\u00a0", "\\u200b");

  // G2, T15
  @Test
  @TestSecurity(
      user = "lot-receive-unseen",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-receive-unseen")})
  void aSpaceNobodySeesAfterACodeMakesNoSecondLot() throws SQLException {
    var s = shop("lot-receive-unseen");
    receive(s.small(), "received", "10", "A1", "2027-02-20").then().statusCode(201);
    for (String unseen : UNSEEN)
      receive(s.small(), "received", "1", "A1" + unseen, "2027-02-20").then().statusCode(201);
    assertEquals(List.of("A1 2027-02-20 12"), LotApi.lots(s.small()));
  }

  // G2, G3, T15
  @Test
  @TestSecurity(
      user = "lot-receive-blank",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-receive-blank")})
  void aCodeNobodyCanSeeIsNoCode() throws SQLException {
    var s = shop("lot-receive-blank");
    var before = stored(s);
    for (String unseen : UNSEEN)
      refused(
          receive(s.small(), "received", "5", unseen, null),
          "code",
          "Give a lot code or an expiry date");
    assertEquals(before, stored(s));
    receive(s.small(), "received", "5", UNSEEN.getFirst(), "2027-02-20")
        .then()
        .statusCode(201)
        .body("lot.code", is(""));
  }

  // G2: goods found expired are recorded, and then written off.
  @Test
  @TestSecurity(
      user = "lot-receive-expired",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-receive-expired")})
  void goodsAlreadyExpiredAreReceivedAndSaidToBe() throws SQLException {
    var s = shop("lot-receive-expired");
    receive(s.loose(), "received", "0.125", "A1", "2027-02-13")
        .then()
        .statusCode(201)
        .body("level.onHand", is(2.625f))
        .body("lot.onHand", is(0.125f))
        .body("lot.expired", is(true))
        .body("lot.daysLeft", is(-1));
  }

  private static void refused(Response response, String field, String message) {
    response
        .then()
        .statusCode(422)
        .body("errors.keySet()", contains(field))
        .body("errors.'" + field + "'", message == null ? notNullValue() : is(message));
  }

  // G3
  @Test
  @TestSecurity(
      user = "lot-receive-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-receive-refused")})
  void eachFieldIsRefusedOutOfItsBoundsAndNothingIsWritten() throws SQLException {
    var s = shop("lot-receive-refused");
    var before = stored(s);
    for (String reason :
        List.of("damaged", "spoiled", "delivered", "count", "opening", "", "Received", "lotted"))
      refused(
          receive(s.small(), reason, "5", "A1", null), "reason", "Use received or returned");

    String[][] quantities = {
      {"null", null},
      {"0", "Use at least 0.001"},
      {"-5", "Use at least 0.001"},
      {"1.5", "Use a whole number"},
      {"1.0001", "Use up to 3 decimal places"},
      {"10000000", "Use at most 9999999.999"},
      {"1e400", "Use at most 9999999.999"},
      {"9999996", "On hand would be above 9999999.999"}
    };
    for (String[] row : quantities)
      refused(receive(s.small(), "received", row[0], "A1", null), "quantity", row[1]);

    for (String none : new String[] {null, "", "   "})
      refused(
          receive(s.small(), "received", "5", none, null),
          "code",
          "Give a lot code or an expiry date");
    var long41 = receive(s.small(), "received", "5", "Ramon".repeat(9).substring(0, 41), null);
    refused(long41, "code", null);
    assertFalse(long41.asString().contains("Ramon"), "the answer repeats the code");

    for (String date :
        List.of("2027-02-30", "2027-2-5", "20/02/2027", "2027-02-20T00:00:00", "soon", ""))
      refused(receive(s.small(), "received", "5", "A1", date), "expiresOn", null);
    refused(
        receive(
            s.small(),
            receipt("received", "5", "A1", null, null, UUID.randomUUID())
                .replaceFirst("}$", ",\"expiresOn\":20270220}")),
        "expiresOn",
        null);
    for (String date : List.of("1999-12-31", "2037-02-15", "2072-02-14"))
      refused(
          receive(s.small(), "received", "5", "A1", date), "expiresOn", "Check the year");

    String note = "Kept for Ramon".repeat(20).substring(0, 201);
    var long201 =
        receive(s.small(), receipt("received", "5", "A1", null, note, UUID.randomUUID()));
    refused(long201, "note", null);
    assertFalse(long201.asString().contains("Ramon"), "the answer repeats the note");
    refused(
        receive(s.small(), "{\"reason\":\"received\",\"quantity\":5,\"code\":\"A1\"}"),
        "idempotencyKey",
        null);
    refused(
        receive(
            s.small(),
            "{\"quantity\":5,\"code\":\"A1\",\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}"),
        "reason",
        null);
    assertEquals(before, stored(s));

    receive(
            s.small(),
            receipt(
                "received",
                "9999995",
                "x".repeat(40),
                "2037-02-14",
                note.substring(0, 200),
                UUID.randomUUID()))
        .then()
        .statusCode(201);
  }

  // G6
  @Test
  @TestSecurity(
      user = "lot-receive-off",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-receive-off")})
  void onlyAProductTrackedByLotTakesGoodsIntoOne() throws SQLException {
    var s = shop("lot-receive-off");
    var before = stored(s);
    receive(s.plain(), "received", "5", "A1", null)
        .then()
        .statusCode(409)
        .body("detail", is("Stock is not tracked for this product"));
    assertEquals(before, stored(s));
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.plain(), "5");
    }
    before = stored(s);
    receive(s.plain(), "received", "5", "A1", null)
        .then()
        .statusCode(409)
        .body("detail", is("Lots are not tracked for this product"));
    assertEquals(before, stored(s));
    LotApi.start(s.puto()).then().statusCode(200);
    receive(s.plain(), "received", "5", "A1", null).then().statusCode(201);
  }

  // G4
  @Test
  @TestSecurity(
      user = "lot-receive-again",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-receive-again")})
  void theSameKeyAndBodyAgainAnswersWithTheSameMovement() throws SQLException {
    var s = shop("lot-receive-again");
    String first =
        receipt("received", "10", "A1", "2027-02-20", "From the plant", UUID.randomUUID());
    int movement =
        receive(s.small(), first).then().statusCode(201).extract().path("movement.id");
    receive(s.small(), "received", "3", "A1", "2027-02-20").then().statusCode(201);

    for (String again : List.of(first, first.replace(":10,", ":10.000,").replace("A1", " A1 ")))
      receive(s.small(), again)
          .then()
          .statusCode(200)
          .body("movement.id", is(movement))
          .body("movement.change", is(10))
          .body("movement.onHandAfter", is(14))
          .body("level.onHand", is(17))
          .body("lot.code", is("A1"))
          .body("lot.onHand", is(13));
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c,
          "UPDATE product SET lots_tracked = false, stock_tracked = false WHERE id = ?",
          s.tocino());
    }
    receive(s.small(), first).then().statusCode(200).body("movement.id", is(movement));
    assertEquals(List.of("A1 2027-02-20 13"), LotApi.lots(s.small()));
  }

  // G4: ten years ahead was good on the day it was sent, and is not asked again.
  @Test
  @TestSecurity(
      user = "lot-receive-later",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-receive-later")})
  void aRepeatIsAnsweredBeforeTheRulesOfTheDay() throws SQLException {
    var s = shop("lot-receive-later");
    clock.pin(manila("2027-02-15T00:10:00"));
    String first = receipt("received", "10", null, "2037-02-15", null, UUID.randomUUID());
    receive(s.small(), first).then().statusCode(201);
    clock.pin(manila("2027-02-14T23:50:00"));
    receive(s.small(), first).then().statusCode(200).body("lot.onHand", is(10));
  }

  // G4
  @Test
  @TestSecurity(
      user = "lot-receive-spent",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-receive-spent")})
  void aSpentKeyWithAnythingElseIsRefusedAndShowsNothing() throws SQLException {
    var s = shop("lot-receive-spent");
    receive(s.small(), "received", "1", "B7", "2027-02-20").then().statusCode(201);
    var key = UUID.randomUUID();
    String date = "2027-02-20";
    String note = "From the plant";
    String first = receipt("received", "10", "A1", date, note, key);
    receive(s.small(), first).then().statusCode(201);
    var before = stored(s);

    List<Response> others =
        List.of(
            receive(s.small(), receipt("received", "12", "A1", date, note, key)),
            receive(s.small(), receipt("returned", "10", "A1", date, note, key)),
            receive(s.small(), receipt("received", "10", "B7", date, note, key)),
            receive(s.small(), receipt("received", "10", "C9", date, note, key)),
            receive(s.small(), receipt("received", "10", null, date, note, key)),
            receive(s.small(), receipt("received", "10", "A1", "2027-02-21", note, key)),
            receive(s.small(), receipt("received", "10", "A1", null, note, key)),
            receive(s.small(), receipt("received", "10", "A1", date, "From the market", key)),
            receive(s.small(), receipt("received", "10", "A1", date, null, key)),
            receive(s.large(), first),
            StockApi.adjust(s.small(), StockApi.adjustment("received", "10", note, key)));
    for (Response other : others)
      other
          .then()
          .statusCode(409)
          .body("detail", is("Idempotency key already used"))
          .body("keySet()", everyItem(not(in(List.of("movement", "level", "lot")))))
          .body(not(containsString("plant")));
    assertEquals(before, stored(s));
  }

  // G3, G4: the shape of a date is asked before its key is, as every field's is.
  @Test
  @TestSecurity(
      user = "lot-receive-year",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-receive-year")})
  void aYearOfMoreThanFourDigitsOrBelowZeroIsRefusedUnderASpentKeyToo() throws SQLException {
    var s = shop("lot-receive-year");
    var key = UUID.randomUUID();
    receive(s.small(), receipt("received", "10", "A1", "2027-02-20", null, key))
        .then()
        .statusCode(201);
    var before = stored(s);
    for (UUID each : List.of(key, UUID.randomUUID()))
      for (String date :
          List.of("+999999999-12-31", "-999999999-01-01", "-4800-01-01", "+10000-01-01"))
        refused(
            receive(s.small(), receipt("received", "10", "A1", date, null, each)),
            "expiresOn",
            null);
    assertEquals(before, stored(s));
  }

  // G3
  @Test
  @TestSecurity(
      user = "lot-receive-text",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-receive-text")})
  void aDateThatIsNotTextIsRefused() throws SQLException {
    var s = shop("lot-receive-text");
    var before = stored(s);
    for (String date : List.of("[2027,2,20]", "[\"2027-02-20\"]", "[]", "{}", "true"))
      refused(
          receive(
              s.small(),
              receipt("received", "5", "A1", null, null, UUID.randomUUID())
                  .replaceFirst("}$", ",\"expiresOn\":" + date + "}")),
          "expiresOn",
          "Invalid value");
    assertEquals(before, stored(s));
  }

  // G5
  @Test
  @TestSecurity(
      user = "lot-receive-fifty",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-receive-fifty")})
  void aFiftyFirstLotWithStockIsRefusedHoweverItIsFilled() throws SQLException {
    var s = shop("lot-receive-fifty");
    long first;
    try (Connection c = source.getConnection()) {
      StockShop.lot(c, s.small(), "Empty", null, "0");
      first = StockShop.fiftyLots(c, s.small());
    }
    var before = stored(s);
    for (String code : List.of("New", "Empty"))
      receive(s.small(), "received", "1", code, null)
          .then()
          .statusCode(409)
          .body("detail", is("This variant already has 50 lots with stock"));
    assertEquals(before, stored(s));
    receive(s.small(), "received", "1", "L50", null).then().statusCode(201);
    receive(s.large(), "received", "1", "New", null).then().statusCode(201);

    LotApi.count(first, "0", "1").then().statusCode(201);
    receive(s.small(), "received", "1", "New", null).then().statusCode(201);
    LotApi.remove(first, "lost", "1").then().statusCode(422);
    receive(s.small(), "received", "1", "Empty", null).then().statusCode(409);
    LotApi.list(s.small()).then().statusCode(200).body("items.size()", is(50));
  }

  // Plan PI15, A-K1
  @Test
  @TestSecurity(
      user = "lot-receive-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-receive-branch")})
  void goodsAreReceivedAtTheBranchNamedAndAtTheFirstWhenNoneIs() throws SQLException {
    var s = shop("lot-receive-branch");
    long main;
    try (Connection c = source.getConnection()) {
      main = BranchFixtures.first(c, s.tenant());
    }
    for (var answer :
        List.of(
            receive(
                s.small(),
                StockApi.at(
                    main, receipt("received", "2", "A1", null, null, UUID.randomUUID()))),
            receive(s.small(), "received", "3", "A1", null)))
      answer
          .then()
          .statusCode(201)
          .body("level.branchId", is((int) main))
          .body("lot.branchId", is((int) main))
          .body("movement.branchId", is((int) main));
    assertEquals(List.of("A1 null 5"), LotApi.lots(s.small()));
  }
}
