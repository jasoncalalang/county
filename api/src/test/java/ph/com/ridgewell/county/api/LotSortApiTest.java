package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.LotApi.sort;
import static ph.com.ridgewell.county.api.LotApi.sorting;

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

/** Goods already on hand put into a lot (plan PI12, N1 to N3 and P3). */
@QuarkusTest
class LotSortApiTest {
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
   * A shop that tracks tocino and longganisa by lot, with 4 of the 250 g and 2.5 kg counted, all in
   * no lot; puto is not tracked.
   */
  private StockShop shop(String subject) throws SQLException {
    StockShop shop;
    try (Connection c = source.getConnection()) {
      shop = StockShop.make(c, subject);
    }
    StockApi.start(
            shop.tocino(),
            StockApi.opening(shop.small(), "4", "0"),
            StockApi.opening(shop.large(), "0", "0"))
        .then()
        .statusCode(200);
    StockApi.start(shop.longganisa(), StockApi.opening(shop.loose(), "2.5", "0"))
        .then()
        .statusCode(200);
    LotApi.start(shop.tocino()).then().statusCode(200);
    LotApi.start(shop.longganisa()).then().statusCode(200);
    return shop;
  }

  private List<Object> stored(StockShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return s.stored(c);
    }
  }

  // N1, and P3: every figure is still the sum of its movements.
  @Test
  @TestSecurity(
      user = "lot-sort",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-sort")})
  void whatIsSortedLeavesTheGoodsInNoLotForItsLotAndTheLevelStays() throws SQLException {
    var s = shop("lot-sort");
    var key = UUID.randomUUID();
    int lot =
        sort(s.small(), sorting("3", " A1 ", "2027-02-20", " Top shelf ", key))
            .then()
            .statusCode(201)
            .body("level.id", is((int) s.small()))
            .body("level.onHand", is(4))
            .body("level.withoutLot", is(1))
            .body("lot.variantId", is((int) s.small()))
            .body("lot.code", is("A1"))
            .body("lot.expiresOn", is("2027-02-20"))
            .body("lot.onHand", is(3))
            .body("lot.daysLeft", is(6))
            .body("movement.at", is("2027-02-14T02:00:00Z"))
            .body("movement.reason", is("lotted"))
            .body("movement.change", is(3))
            .body("movement.onHandAfter", is(4))
            .body("movement.note", is("Top shelf"))
            .body("movement.lotCode", is("A1"))
            .extract()
            .path("lot.id");

    StockApi.movements(s.small(), "")
        .then()
        .statusCode(200)
        .body("items.reason", contains("lotted", "lotted", "opening"))
        .body("items.change", contains(3, -3, 4))
        .body("items.onHandAfter", contains(4, 1, 4))
        .body("items.note", contains("Top shelf", "", ""))
        .body("items.lotId", contains(is(lot), nullValue(), nullValue()));
    sort(s.small(), "1", "a1", "2027-02-20")
        .then()
        .statusCode(201)
        .body("level.withoutLot", is(0))
        .body("lot.id", is(lot))
        .body("lot.onHand", is(4));
    sort(s.loose(), "0.125", null, "2027-02-13")
        .then()
        .statusCode(201)
        .body("level.withoutLot", is(2.375f))
        .body("lot.expired", is(true));
    assertEquals(List.of("A1 2027-02-20 4"), LotApi.lots(s.small()));
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of(
              List.of("level 0", "A1 0"), List.of("level 0"), List.of("level 0", " 0")),
          List.of(
              StockShop.outOfStep(c, s.small()),
              StockShop.outOfStep(c, s.large()),
              StockShop.outOfStep(c, s.loose())));
      assertEquals(
          "3",
          TestSql.one(
                  c,
                  "SELECT trim_scale(change)::text AS n FROM stock_movement WHERE tenant_id = ? AND"
                      + " idempotency_key = ?",
                  s.tenant(),
                  key)
              .get("n"),
          "the key is on the movement that names the lot");
    }
  }

  private static void refused(Response response, String field, String message) {
    response
        .then()
        .statusCode(422)
        .body("errors.keySet()", contains(field))
        .body("errors.'" + field + "'", message == null ? notNullValue() : is(message));
  }

  // N2
  @Test
  @TestSecurity(
      user = "lot-sort-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-sort-refused")})
  void eachFieldIsRefusedOutOfItsBoundsAndNothingIsWritten() throws SQLException {
    var s = shop("lot-sort-refused");
    var before = stored(s);
    String[][] quantities = {
      {"5", "Only 4 without a lot"},
      {"null", null},
      {"0", "Use at least 0.001"},
      {"-3", "Use at least 0.001"},
      {"1.5", "Use a whole number"},
      {"1.0001", "Use up to 3 decimal places"},
      {"10000000", "Use at most 9999999.999"},
      {"1e400", "Use at most 9999999.999"}
    };
    for (String[] row : quantities) refused(sort(s.small(), row[0], "A1", null), "quantity", row[1]);
    refused(sort(s.loose(), "2.501", "A1", null), "quantity", "Only 2.5 without a lot");
    refused(sort(s.large(), "1", "A1", null), "quantity", "Nothing without a lot");

    for (String none : new String[] {null, "", "   "})
      refused(sort(s.small(), "3", none, null), "code", "Give a lot code or an expiry date");
    var long41 = sort(s.small(), "3", "Ramon".repeat(9).substring(0, 41), null);
    refused(long41, "code", null);
    assertFalse(long41.asString().contains("Ramon"), "the answer repeats the code");
    for (String date : List.of("2027-02-30", "20/02/2027", "+10000-01-01", "soon", ""))
      refused(sort(s.small(), "3", "A1", date), "expiresOn", null);
    for (String date : List.of("1999-12-31", "2037-02-15"))
      refused(sort(s.small(), "3", "A1", date), "expiresOn", "Check the year");

    String note = "Kept for Ramon".repeat(20).substring(0, 201);
    var long201 = sort(s.small(), sorting("3", "A1", null, note, UUID.randomUUID()));
    refused(long201, "note", null);
    assertFalse(long201.asString().contains("Ramon"), "the answer repeats the note");
    refused(sort(s.small(), "{\"quantity\":3,\"code\":\"A1\"}"), "idempotencyKey", null);
    assertEquals(before, stored(s));

    sort(
            s.small(),
            sorting("4", "x".repeat(40), "2037-02-14", note.substring(0, 200), UUID.randomUUID()))
        .then()
        .statusCode(201);
  }

  // N3
  @Test
  @TestSecurity(
      user = "lot-sort-again",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-sort-again")})
  void theSameKeyAndBodyAgainAnswersWithTheSameMovementAndAnythingElseIsRefused()
      throws SQLException {
    var s = shop("lot-sort-again");
    var key = UUID.randomUUID();
    String date = "2027-02-20";
    String first = sorting("3", "A1", date, "Top shelf", key);
    int movement = sort(s.small(), first).then().statusCode(201).extract().path("movement.id");
    sort(s.small(), "1", "B7", date).then().statusCode(201);
    var before = stored(s);

    for (String again : List.of(first, first.replace(":3,", ":3.000,").replace("A1", " a1 ")))
      sort(s.small(), again)
          .then()
          .statusCode(200)
          .body("movement.id", is(movement))
          .body("movement.change", is(3))
          .body("level.withoutLot", is(0))
          .body("lot.onHand", is(3));
    for (Response other :
        List.of(
            sort(s.small(), sorting("2", "A1", date, "Top shelf", key)),
            sort(s.small(), sorting("3", "B7", date, "Top shelf", key)),
            sort(s.small(), sorting("3", null, date, "Top shelf", key)),
            sort(s.small(), sorting("3", "A1", "2027-02-21", "Top shelf", key)),
            sort(s.small(), sorting("3", "A1", null, "Top shelf", key)),
            sort(s.small(), sorting("3", "A1", date, null, key)),
            sort(s.large(), first),
            LotApi.receive(
                s.small(), LotApi.receipt("received", "3", "A1", date, "Top shelf", key))))
      other
          .then()
          .statusCode(409)
          .body("detail", is("Idempotency key already used"))
          .body(not(containsString("shelf")));
    assertEquals(before, stored(s));

    LotApi.remove(((Integer) LotApi.list(s.small()).path("items[0].id")), "lost", "3")
        .then()
        .statusCode(201);
    sort(s.small(), first).then().statusCode(200).body("lot.onHand", is(0));
  }

  // N3
  @Test
  @TestSecurity(
      user = "lot-sort-off",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-sort-off")})
  void onlyAProductTrackedByLotIsSorted() throws SQLException {
    var s = shop("lot-sort-off");
    var before = stored(s);
    sort(s.plain(), "2", "A1", null)
        .then()
        .statusCode(409)
        .body("detail", is("Stock is not tracked for this product"));
    assertEquals(before, stored(s));
    StockApi.start(s.puto(), StockApi.opening(s.plain(), "5", "0")).then().statusCode(200);
    before = stored(s);
    sort(s.plain(), "2", "A1", null)
        .then()
        .statusCode(409)
        .body("detail", is("Lots are not tracked for this product"));
    assertEquals(before, stored(s));
    LotApi.start(s.puto()).then().statusCode(200);
    sort(s.plain(), "2", "A1", null).then().statusCode(201);
  }

  // N3
  @Test
  @TestSecurity(
      user = "lot-sort-fifty",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-sort-fifty")})
  void aFiftyFirstLotWithStockIsNotSortedInto() throws SQLException {
    var s = shop("lot-sort-fifty");
    try (Connection c = source.getConnection()) {
      StockShop.lot(c, s.small(), "Empty", null, "0");
      StockShop.fiftyLots(c, s.small());
    }
    var before = stored(s);
    for (String code : List.of("New", "Empty"))
      sort(s.small(), "1", code, null)
          .then()
          .statusCode(409)
          .body("detail", is("This variant already has 50 lots with stock"));
    assertEquals(before, stored(s));
    sort(s.small(), "1", "L50", null).then().statusCode(201).body("lot.onHand", is(2));
  }

  // Plan PI15, A-K1
  @Test
  @TestSecurity(
      user = "lot-sort-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-sort-branch")})
  void goodsAreSortedAtTheBranchNamedAndAtTheFirstWhenNoneIs() throws SQLException {
    var s = shop("lot-sort-branch");
    long main;
    try (Connection c = source.getConnection()) {
      main = BranchFixtures.first(c, s.tenant());
    }
    for (var answer :
        List.of(
            sort(
                s.small(),
                StockApi.at(main, sorting("1", "A1", null, null, UUID.randomUUID()))),
            sort(s.small(), sorting("2", "A1", null, null, UUID.randomUUID()))))
      answer
          .then()
          .statusCode(201)
          .body("level.branchId", is((int) main))
          .body("lot.branchId", is((int) main))
          .body("movement.branchId", is((int) main));
    assertEquals(List.of("A1 null 3"), LotApi.lots(s.small()));
  }
}
