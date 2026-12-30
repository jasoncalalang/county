package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.LotApi.remove;
import static ph.com.ridgewell.county.api.StockApi.adjustment;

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

/** Goods written off from one lot (plan PI12, W1 to W3). */
@QuarkusTest
class LotRemovalApiTest {
  private static final String MARKUP = "<b>A1</b>";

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

  /** A shop with 4 of the 250 g in no lot, 10 in a lot named by markup and 6 in an expired one. */
  private record Lots(StockShop shop, long lot, long expired) {}

  private Lots shop(String ownerSubject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var shop = StockShop.make(c, ownerSubject);
      StockShop.track(c, shop.small(), "4");
      StockShop.lots(c, shop.tocino());
      return new Lots(
          shop,
          StockShop.lot(c, shop.small(), MARKUP, "2027-02-20", "10"),
          StockShop.lot(c, shop.small(), "B7", "2027-02-13", "6"));
    }
  }

  private List<Object> stored(Lots of) throws SQLException {
    try (Connection c = source.getConnection()) {
      return of.shop().stored(c);
    }
  }

  // W1
  @Test
  @TestSecurity(
      user = "lot-remove",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-remove")})
  void whatIsWrittenOffLeavesItsLotAndTheLevel() throws SQLException {
    var s = shop("lot-remove");
    remove(s.lot(), adjustment("spoiled", "3", " Freezer off ", UUID.randomUUID()))
        .then()
        .statusCode(201)
        .body("level.id", is((int) s.shop().small()))
        .body("level.onHand", is(17))
        .body("level.withoutLot", is(4))
        .body("lot.id", is((int) s.lot()))
        .body("lot.code", is(MARKUP))
        .body("lot.onHand", is(7))
        .body("movement.reason", is("spoiled"))
        .body("movement.change", is(-3))
        .body("movement.onHandAfter", is(17))
        .body("movement.note", is("Freezer off"))
        .body("movement.lotId", is((int) s.lot()))
        .body("movement.lotCode", is(MARKUP));
    for (String reason : List.of("damaged", "lost", "own_use"))
      remove(s.lot(), reason, "1").then().statusCode(201).body("movement.reason", is(reason));
    remove(s.expired(), "spoiled", "6")
        .then()
        .statusCode(201)
        .body("lot.expired", is(true))
        .body("lot.onHand", is(0));
    assertEquals(List.of(MARKUP + " 2027-02-20 4"), LotApi.lots(s.shop().small()));
  }

  private static void refused(Response response, String field, String message) {
    response
        .then()
        .statusCode(422)
        .body("errors.keySet()", contains(field))
        .body("errors.'" + field + "'", message == null ? notNullValue() : is(message));
  }

  // W2
  @Test
  @TestSecurity(
      user = "lot-remove-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-remove-refused")})
  void eachFieldIsRefusedOutOfItsBoundsAndNothingIsWritten() throws SQLException {
    var s = shop("lot-remove-refused");
    remove(s.lot(), "lost", "3").then().statusCode(201);
    var before = stored(s);
    for (String reason : List.of("received", "returned", "delivered", "count", "", "Lost"))
      refused(
          remove(s.lot(), reason, "1"), "reason", "Use damaged, spoiled, lost or own_use");
    String[][] quantities = {
      {"null", null},
      {"0", "Use at least 0.001"},
      {"-1", "Use at least 0.001"},
      {"1.5", "Use a whole number"},
      {"1.0001", "Use up to 3 decimal places"},
      {"10000000", "Use at most 9999999.999"},
      {"8", "Only 7 in this lot: count it instead"}
    };
    for (String[] row : quantities)
      refused(remove(s.lot(), "lost", row[0]), "quantity", row[1]);
    String note = "Kept for Ramon".repeat(20).substring(0, 201);
    var tooLong = remove(s.lot(), adjustment("lost", "1", note, UUID.randomUUID()));
    refused(tooLong, "note", null);
    assertFalse(tooLong.asString().contains("Ramon"), "the answer repeats the note");
    refused(remove(s.lot(), "{\"reason\":\"lost\",\"quantity\":1}"), "idempotencyKey", null);
    assertEquals(before, stored(s));

    remove(s.lot(), "lost", "7").then().statusCode(201).body("lot.onHand", is(0));
    refused(
        remove(s.lot(), "lost", "1"), "quantity", "Nothing in this lot: count it instead");
  }

  // W3
  @Test
  @TestSecurity(
      user = "lot-remove-again",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-remove-again")})
  void aSpentKeyAnswersOnlyTheRequestThatWroteIt() throws SQLException {
    var s = shop("lot-remove-again");
    var key = UUID.randomUUID();
    String all = adjustment("lost", "10", "Freezer 2", key);
    int movement = remove(s.lot(), all).then().statusCode(201).extract().path("movement.id");
    var before = stored(s);
    remove(s.lot(), all)
        .then()
        .statusCode(200)
        .body("movement.id", is(movement))
        .body("lot.onHand", is(0));
    for (Response other :
        List.of(
            remove(s.lot(), adjustment("lost", "9", "Freezer 2", key)),
            remove(s.lot(), adjustment("spoiled", "10", "Freezer 2", key)),
            remove(s.lot(), adjustment("lost", "10", null, key)),
            remove(s.expired(), all),
            StockApi.adjust(s.shop().small(), all)))
      other
          .then()
          .statusCode(409)
          .body("detail", is("Idempotency key already used"))
          .body(not(containsString("Freezer")));
    assertEquals(before, stored(s));
  }

  // G4, once a lot can be emptied
  @Test
  @TestSecurity(
      user = "lot-remove-receipt",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-remove-receipt")})
  void aReceiptIsAnsweredAgainAfterItsLotWasEmptiedAndItsKeyRemovesNothing()
      throws SQLException {
    var s = shop("lot-remove-receipt");
    var key = UUID.randomUUID();
    String first = LotApi.receipt("received", "5", "C9", null, null, key);
    int lot =
        LotApi.receive(s.shop().small(), first).then().statusCode(201).extract().path("lot.id");
    remove(lot, "lost", "5").then().statusCode(201);
    LotApi.receive(s.shop().small(), first)
        .then()
        .statusCode(200)
        .body("lot.id", is(lot))
        .body("lot.onHand", is(0));
    for (String reason : List.of("lost", "damaged"))
      remove(lot, adjustment(reason, "5", null, key))
          .then()
          .statusCode(409)
          .body("detail", is("Idempotency key already used"));
  }

  @Test
  @TestSecurity(
      user = "lot-remove-off",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "lot-remove-off")})
  void nothingIsWrittenOffFromALotWhileLotsOrStockAreNotTracked() throws SQLException {
    var s = shop("lot-remove-off");
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c, "UPDATE product SET lots_tracked = false WHERE id = ?", s.shop().tocino());
    }
    remove(s.lot(), "lost", "1")
        .then()
        .statusCode(409)
        .body("detail", is("Lots are not tracked for this product"));
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c, "UPDATE product SET stock_tracked = false WHERE id = ?", s.shop().tocino());
    }
    remove(s.lot(), "lost", "1")
        .then()
        .statusCode(409)
        .body("detail", is("Stock is not tracked for this product"));
  }
}
