package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static ph.com.ridgewell.county.api.StockApi.adjustment;
import static ph.com.ridgewell.county.api.StockApi.count;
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
import org.junit.jupiter.api.Test;

/** Stock counted again, against what was shown as on hand (plan PI11, C1 to C4). */
@QuarkusTest
class StockCountApiTest {
  @Inject AgroalDataSource source;

  /** A shop with 40 of the 250 g on hand and 2.5 kg of the longganisa; puto is not tracked. */
  private StockShop shop(String ownerSubject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var shop = StockShop.make(c, ownerSubject);
      StockShop.track(c, shop.small(), "40");
      StockShop.track(c, shop.loose(), "2.5");
      return shop;
    }
  }

  private List<Object> stored(StockShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return s.stored(c);
    }
  }

  private List<String> movements(long variant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return StockShop.movements(c, variant);
    }
  }

  // C1
  @Test
  @TestSecurity(
      user = "stock-count",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-count")})
  void aCountWritesTheDifferenceAndAnEqualOneWritesNone() throws SQLException {
    var s = shop("stock-count");
    count(s.small(), counted("37", "40", " Freezer 2 ", UUID.randomUUID()))
        .then()
        .statusCode(201)
        .body("level.id", is((int) s.small()))
        .body("level.onHand", is(37))
        .body("movement.reason", is("count"))
        .body("movement.change", is(-3))
        .body("movement.onHandAfter", is(37))
        .body("movement.note", is("Freezer 2"))
        .body("movement.orderId", nullValue())
        .body("movement.actorRole", is("owner"));
    count(s.small(), "37", "37.000").then().statusCode(201).body("movement.change", is(0));
    count(s.loose(), "2.125", "2.5").then().statusCode(201).body("level.onHand", is(2.125f));

    assertEquals(List.of("count -3 37", "count 0 37"), movements(s.small()));
    assertEquals(List.of("count -0.375 2.125"), movements(s.loose()));
  }

  // C2
  @Test
  @TestSecurity(
      user = "stock-count-stale",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-count-stale")})
  void aCountAgainstAnotherFigureThanIsOnHandIsRefusedWithTheFigureNow() throws SQLException {
    var s = shop("stock-count-stale");
    var before = stored(s);
    count(s.small(), "37", "41")
        .then()
        .statusCode(409)
        .body("detail", is("Stock on hand is now 40"));
    count(s.loose(), "2", "2").then().statusCode(409).body("detail", is("Stock on hand is now 2.5"));
    count(s.plain(), "37", "0")
        .then()
        .statusCode(409)
        .body("detail", is("Stock is not tracked for this product"));
    assertEquals(before, stored(s));
  }

  // C3
  @Test
  @TestSecurity(
      user = "stock-count-short",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-count-short")})
  void aCountBelowWhatIsPromisedIsSaved() throws SQLException {
    var s = shop("stock-count-short");
    try (Connection c = source.getConnection()) {
      s.order(c, "placed", StockShop.line(s.smallCase(), "1"));
    }
    count(s.small(), "20", "40")
        .then()
        .statusCode(201)
        .body("level.onHand", is(20))
        .body("level.committed", is(24))
        .body("level.available", is(-4));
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
      user = "stock-count-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-count-refused")})
  void eachFieldIsRefusedOutOfItsBounds() throws SQLException {
    var s = shop("stock-count-refused");
    var before = stored(s);
    String key = ",\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}";
    String[][] counts = {
      {"null", null},
      {"-1", "Use 0 or more"},
      {"1.5", "Use a whole number"},
      {"1.0001", "Use up to 3 decimal places"},
      {"10000000", "Use at most 9999999.999"},
      {"1e400", "Use at most 9999999.999"}
    };
    for (String[] row : counts) refused(count(s.small(), row[0], "40"), "counted", row[1]);
    refused(count(s.loose(), "0.0001", "2.5"), "counted", "Use up to 3 decimal places");
    refused(count(s.small(), "{\"expectedOnHand\":40" + key), "counted", null);
    refused(count(s.small(), "{\"counted\":40" + key), "expectedOnHand", null);
    for (String shown : List.of("null", "40.0001", "100000000000", "-100000000000", "1e400"))
      refused(count(s.small(), "37", shown), "expectedOnHand", null);
    String note = "Kept for Ramon".repeat(20).substring(0, 201);
    var tooLong = count(s.small(), counted("37", "40", note, UUID.randomUUID()));
    refused(tooLong, "note", null);
    assertFalse(tooLong.asString().contains("Ramon"), "the answer repeats the note");
    refused(count(s.small(), "{\"counted\":37,\"expectedOnHand\":40}"), "idempotencyKey", null);
    assertEquals(before, stored(s));

    count(s.small(), "0", "40").then().statusCode(201).body("level.onHand", is(0));
  }

  // C4, T16
  @Test
  @TestSecurity(
      user = "stock-count-zero",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-count-zero")})
  void aZeroTypedWithAHugeExponentIsACountOfNothing() throws SQLException {
    var s = shop("stock-count-zero");
    count(s.small(), "0e-100000", "40").then().statusCode(201).body("level.onHand", is(0));
    count(s.loose(), "0e-100000", "2.5").then().statusCode(201).body("level.onHand", is(0));
    assertEquals(List.of("count -40 0"), movements(s.small()));
    assertEquals(List.of("count -2.5 0"), movements(s.loose()));
  }

  // C4
  @Test
  @TestSecurity(
      user = "stock-count-again",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-count-again")})
  void theSameKeyAndBodyAgainIsAnsweredWhateverIsOnHandNow() throws SQLException {
    var s = shop("stock-count-again");
    String first = counted("37", "40", "Freezer 2", UUID.randomUUID());
    int movement =
        count(s.small(), first).then().statusCode(201).extract().path("movement.id");
    StockApi.adjust(s.small(), "received", "10").then().statusCode(201);

    count(s.small(), first)
        .then()
        .statusCode(200)
        .body("movement.id", is(movement))
        .body("movement.onHandAfter", is(37))
        .body("level.onHand", is(47));
    StockApi.stop(s.tocino()).then().statusCode(200);
    count(s.small(), first).then().statusCode(200).body("movement.id", is(movement));

    assertEquals(List.of("count -3 37", "received 10 47"), movements(s.small()));
  }

  // C4
  @Test
  @TestSecurity(
      user = "stock-count-spent",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-count-spent")})
  void aSpentKeyWithAnythingElseIsRefusedAndShowsNothing() throws SQLException {
    var s = shop("stock-count-spent");
    var key = UUID.randomUUID();
    String first = counted("37", "40", "Freezer 2", key);
    count(s.small(), first).then().statusCode(201);
    var before = stored(s);

    for (Response other :
        List.of(
            count(s.small(), counted("38", "37", "Freezer 2", key)),
            count(s.small(), counted("37", "37", "Freezer 3", key)),
            count(s.small(), counted("37", "37", null, key)),
            count(s.large(), counted("37", "0", "Freezer 2", key)),
            count(s.plain(), first),
            StockApi.adjust(s.small(), adjustment("lost", "3", "Freezer 2", key))))
      other
          .then()
          .statusCode(409)
          .body("detail", is("Idempotency key already used"))
          .body("keySet()", everyItem(not(in(List.of("movement", "level")))))
          .body(not(containsString("Freezer")));
    assertEquals(before, stored(s));
  }

  // C4: more was delivered than was counted, and the count puts it right.
  @Test
  @TestSecurity(
      user = "stock-count-widest",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-count-widest")})
  void aCountMayAddMoreThanAnAdjustmentMay() throws SQLException {
    var s = shop("stock-count-widest");
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.loose(), "-5");
    }
    count(s.loose(), "9999999.999", "-5").then().statusCode(201);
    assertEquals(List.of("count 10000004.999 9999999.999"), movements(s.loose()));
  }

  // Plan PI12, V3: a count is of all of a variant, and what differs is put on the goods in no lot.
  @Test
  @TestSecurity(
      user = "stock-count-by-lot",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-count-by-lot")})
  void aCountOfAVariantChangesNoLot() throws SQLException {
    var s = shop("stock-count-by-lot");
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.small(), "2");
      StockShop.lots(c, s.tocino());
      StockShop.lot(c, s.small(), "A1", "2027-02-20", "8");
    }
    count(s.small(), "11", "10")
        .then()
        .statusCode(201)
        .body("level.onHand", is(11))
        .body("level.withoutLot", is(3))
        .body("movement.lotId", nullValue());
    count(s.small(), "5", "11")
        .then()
        .statusCode(201)
        .body("level.onHand", is(5))
        .body("level.withoutLot", is(-3));
    assertEquals(List.of("A1 2027-02-20 8"), LotApi.lots(s.small()));
  }

  // Plan PI15, A-K1
  @Test
  @TestSecurity(
      user = "stock-count-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-count-branch")})
  void stockIsCountedAtTheBranchNamedAndAtTheFirstWhenNoneIs() throws SQLException {
    var s = shop("stock-count-branch");
    long main;
    try (Connection c = source.getConnection()) {
      main = BranchFixtures.first(c, s.tenant());
    }
    for (var answer :
        List.of(
            count(s.small(), StockApi.at(main, counted("37", "40", null, UUID.randomUUID()))),
            count(s.small(), counted("36", "37", null, UUID.randomUUID()))))
      answer
          .then()
          .statusCode(201)
          .body("level.branchId", is((int) main))
          .body("movement.branchId", is((int) main));
    assertEquals(List.of("count -3 37", "count -1 36"), movements(s.small()));
  }
}
