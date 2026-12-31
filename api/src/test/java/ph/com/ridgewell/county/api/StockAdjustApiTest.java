package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.StockApi.adjust;
import static ph.com.ridgewell.county.api.StockApi.adjustment;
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
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** Stock received, returned or written off by hand (plan PI11, A1 to A6). */
@QuarkusTest
class StockAdjustApiTest {
  private static final Instant AT = manila("2026-12-24T10:15:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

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

  // A1
  @Test
  @TestSecurity(
      user = "stock-adjust-staff",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-adjust-staff")})
  void whatAStaffMemberReceivesIsAddedAndTheMovementNamesThem() throws SQLException {
    var s = shop("stock-adjust-staff-owner");
    long staff;
    try (Connection c = source.getConnection()) {
      staff = TestOwners.addStaff(c, s.tenant(), "stock-adjust-staff");
      TestSql.execute(c, "UPDATE app_user SET display_name = 'Ana' WHERE id = ?", staff);
      s.order(c, "placed", StockShop.line(s.smallCase(), "1"));
    }
    clock.pin(AT);

    adjust(s.small(), adjustment("received", "10", "  From the plant ", UUID.randomUUID()))
        .then()
        .statusCode(201)
        .body("level.id", is((int) s.small()))
        .body("level.onHand", is(50))
        .body("level.committed", is(24))
        .body("level.available", is(26))
        .body("movement.id", notNullValue())
        .body("movement.at", is("2026-12-24T02:15:00Z"))
        .body("movement.reason", is("received"))
        .body("movement.change", is(10))
        .body("movement.onHandAfter", is(50))
        .body("movement.note", is("From the plant"))
        .body("movement.orderId", nullValue())
        .body("movement.orderNumber", nullValue())
        .body("movement.actorName", is("Ana"))
        .body("movement.actorRole", is("staff"));

    assertEquals(List.of("received 10 50"), movements(s.small()));
    assertEquals(List.of(), movements(s.large()));
  }

  // A2
  @Test
  @TestSecurity(
      user = "stock-adjust-reasons",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-adjust-reasons")})
  void eachReasonMovesTheStockItsOwnWay() throws SQLException {
    var s = shop("stock-adjust-reasons");
    for (String reason :
        List.of("received", "returned", "damaged", "spoiled", "lost", "own_use"))
      adjust(s.small(), reason, "5")
          .then()
          .statusCode(201)
          .body("movement.reason", is(reason))
          .body("movement.actorName", nullValue())
          .body("movement.actorRole", is("owner"));
    adjust(s.loose(), "spoiled", "0.125").then().statusCode(201).body("level.onHand", is(2.375f));
    assertEquals(
        List.of(
            "received 5 45",
            "returned 5 50",
            "damaged -5 45",
            "spoiled -5 40",
            "lost -5 35",
            "own_use -5 30"),
        movements(s.small()));
    assertEquals(List.of("spoiled -0.125 2.375"), movements(s.loose()));
  }

  private static void refused(Response response, String field, String message) {
    response
        .then()
        .statusCode(422)
        .body("errors.keySet()", contains(field))
        .body("errors.'" + field + "'", message == null ? notNullValue() : is(message));
  }

  // A3
  @Test
  @TestSecurity(
      user = "stock-adjust-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-adjust-refused")})
  void eachFieldIsRefusedOutOfItsBoundsAndNothingIsWritten() throws SQLException {
    var s = shop("stock-adjust-refused");
    var before = stored(s);
    for (String reason :
        List.of("correction", "opening", "count", "delivered", "", "Received", " received"))
      refused(
          adjust(s.small(), reason, "5"),
          "reason",
          "Use received, returned, damaged, spoiled, lost or own_use");
    String key = "\"idempotencyKey\":\"" + UUID.randomUUID() + "\"";
    refused(adjust(s.small(), "{\"quantity\":5," + key + "}"), "reason", null);
    refused(adjust(s.small(), "{\"reason\":\"received\"," + key + "}"), "quantity", null);
    String[][] quantities = {
      {"null", null},
      {"0", "Use at least 0.001"},
      {"-5", "Use at least 0.001"},
      {"1.5", "Use a whole number"},
      {"1.0001", "Use up to 3 decimal places"},
      {"10000000", "Use at most 9999999.999"},
      {"1e400", "Use at most 9999999.999"}
    };
    for (String[] row : quantities)
      refused(adjust(s.small(), "received", row[0]), "quantity", row[1]);
    refused(
        adjust(s.loose(), "received", "0.0001"), "quantity", "Use at least 0.001");
    refused(
        adjust(s.small(), "damaged", "41"),
        "quantity",
        "Only 40 on hand: count the stock instead");
    refused(
        adjust(s.loose(), "lost", "2.501"),
        "quantity",
        "Only 2.5 on hand: count the stock instead");
    refused(
        adjust(s.small(), "received", "9999999"),
        "quantity",
        "On hand would be above 9999999.999");
    String note = "Kept for Ramon".repeat(20).substring(0, 201);
    var long201 = adjust(s.small(), adjustment("received", "5", note, UUID.randomUUID()));
    refused(long201, "note", null);
    assertFalse(long201.asString().contains("Ramon"), "the answer repeats the note");
    refused(adjust(s.small(), "{\"reason\":\"received\",\"quantity\":5}"), "idempotencyKey", null);
    refused(
        adjust(
            s.small(), "{\"reason\":\"received\",\"quantity\":5,\"idempotencyKey\":\"again\"}"),
        "idempotencyKey",
        null);
    assertEquals(before, stored(s));

    adjust(s.small(), adjustment("damaged", "40", note.substring(0, 200), UUID.randomUUID()))
        .then()
        .statusCode(201)
        .body("level.onHand", is(0));
  }

  // A3: goods come back or in while more was delivered than was counted.
  @Test
  @TestSecurity(
      user = "stock-adjust-negative",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-adjust-negative")})
  void anAdditionMayLeaveLessThanNothingAndARemovalMayNot() throws SQLException {
    var s = shop("stock-adjust-negative");
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.small(), "-12");
    }
    adjust(s.small(), "received", "5").then().statusCode(201).body("level.onHand", is(-7));
    refused(
        adjust(s.small(), "lost", "1"),
        "quantity",
        "Nothing on hand: count the stock instead");
  }

  // A4
  @Test
  @TestSecurity(
      user = "stock-adjust-again",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-adjust-again")})
  void theSameKeyAndBodyAgainAnswersWithTheSameMovement() throws SQLException {
    var s = shop("stock-adjust-again");
    String all = adjustment("spoiled", "40", "Freezer off", UUID.randomUUID());
    int movement =
        adjust(s.small(), all)
            .then()
            .statusCode(201)
            .body("level.onHand", is(0))
            .extract()
            .path("movement.id");

    // 40 less than nothing is refused, and this is not another 40.
    adjust(s.small(), all.replace(":40,", ":40.000,"))
        .then()
        .statusCode(200)
        .body("movement.id", is(movement))
        .body("movement.change", is(-40))
        .body("movement.note", is("Freezer off"))
        .body("level.onHand", is(0));
    StockApi.stop(s.tocino()).then().statusCode(200);
    adjust(s.small(), all).then().statusCode(200).body("movement.id", is(movement));

    assertEquals(List.of("spoiled -40 0"), movements(s.small()));
  }

  // A4
  @Test
  @TestSecurity(
      user = "stock-adjust-spent",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-adjust-spent")})
  void aSpentKeyWithAnythingElseIsRefusedAndShowsNothing() throws SQLException {
    var s = shop("stock-adjust-spent");
    var key = UUID.randomUUID();
    String first = adjustment("received", "10", "From the plant", key);
    adjust(s.small(), first).then().statusCode(201);
    var before = stored(s);

    List<Response> others =
        List.of(
            adjust(s.small(), adjustment("received", "12", "From the plant", key)),
            adjust(s.small(), adjustment("returned", "10", "From the plant", key)),
            adjust(s.small(), adjustment("lost", "10", "From the plant", key)),
            adjust(s.small(), adjustment("received", "10", "From the market", key)),
            adjust(s.small(), adjustment("received", "10", null, key)),
            adjust(s.large(), first),
            adjust(s.plain(), first),
            StockApi.count(s.small(), counted("50", "50", "From the plant", key)));
    for (Response other : others)
      other
          .then()
          .statusCode(409)
          .body("detail", is("Idempotency key already used"))
          .body("keySet()", everyItem(not(in(List.of("movement", "level")))))
          .body(not(containsString("plant")));
    assertEquals(before, stored(s));
  }

  // A5
  @Test
  @TestSecurity(
      user = "stock-adjust-untracked",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-adjust-untracked")})
  void theStockOfAnUntrackedProductIsNotAdjusted() throws SQLException {
    var s = shop("stock-adjust-untracked");
    var before = stored(s);
    for (String reason : List.of("received", "lost"))
      adjust(s.plain(), reason, "5")
          .then()
          .statusCode(409)
          .body("detail", is("Stock is not tracked for this product"));
    assertEquals(before, stored(s));
  }

  // A5
  @Test
  @TestSecurity(
      user = "stock-adjust-claims",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-adjust-claims")})
  void anActorATimeAResultOrATenantInTheBodyChangesNothing() throws SQLException {
    var s = shop("stock-adjust-claims");
    StockShop other;
    try (Connection c = source.getConnection()) {
      other = StockShop.make(c, "stock-adjust-claims-other");
    }
    clock.pin(AT);
    String plain = adjustment("received", "5", null, UUID.randomUUID());
    adjust(
            s.small(),
            plain.replaceFirst(
                "}$",
                ",\"actorUserId\":1,\"at\":\"2020-01-01T00:00:00Z\",\"onHandAfter\":900,"
                    + "\"change\":900,\"onHand\":900,\"tenantId\":"
                    + other.tenant()
                    + "}"))
        .then()
        .statusCode(201);
    try (Connection c = source.getConnection()) {
      var movement =
          TestSql.one(c, "SELECT * FROM stock_movement WHERE variant_id = ?", s.small());
      assertEquals(s.tenant(), AuditRows.id(movement, "tenant_id"));
      assertEquals(AuditRows.owner(c, s.tenant()), AuditRows.id(movement, "actor_user_id"));
      assertEquals(AT, AuditRows.instant(movement.get("at")));
      assertEquals(List.of("received 5 45"), StockShop.movements(c, s.small()));
      assertEquals(
          List.of(),
          TestSql.rows(c, "SELECT id FROM stock_movement WHERE tenant_id = ?", other.tenant()));
    }
  }

  // A6
  @Test
  @TestSecurity(
      user = "stock-adjust-markup",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-adjust-markup")})
  void aNoteOfMarkupIsStoredAndAnsweredAsThatText() throws SQLException {
    var s = shop("stock-adjust-markup");
    String markup = "<img src=x onerror=alert(1)>";
    adjust(s.small(), adjustment("received", "5", markup, UUID.randomUUID()))
        .then()
        .statusCode(201)
        .body("movement.note", is(markup));
    try (Connection c = source.getConnection()) {
      assertEquals(
          markup,
          TestSql.one(c, "SELECT note FROM stock_movement WHERE variant_id = ?", s.small())
              .get("note"));
    }
  }

  /** A shop whose tocino is tracked by lot, with 8 of the 250 g in a lot and this many in none. */
  private StockShop byLot(String ownerSubject, String withoutLot) throws SQLException {
    var s = shop(ownerSubject);
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.small(), withoutLot);
      StockShop.lots(c, s.tocino());
      StockShop.lot(c, s.small(), "A1", "2027-02-20", "8");
      return s;
    }
  }

  // Plan PI12, V1
  @Test
  @TestSecurity(
      user = "stock-adjust-by-lot",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-adjust-by-lot")})
  void goodsOfAProductTrackedByLotComeInIntoALotOnly() throws SQLException {
    var s = byLot("stock-adjust-by-lot", "2");
    var before = stored(s);
    for (String reason : List.of("received", "returned"))
      adjust(s.small(), reason, "5")
          .then()
          .statusCode(409)
          .body("detail", is("This product is tracked by lot: receive into a lot"));
    assertEquals(before, stored(s));
    for (String reason : List.of("received", "returned"))
      adjust(s.loose(), reason, "5").then().statusCode(201);
  }

  // Plan PI12, V2
  @Test
  @TestSecurity(
      user = "stock-adjust-without-lot",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-adjust-without-lot")})
  void aRemovalOfAVariantTakesNothingThatIsInALot() throws SQLException {
    var s = byLot("stock-adjust-without-lot", "2");
    var before = stored(s);
    refused(
        adjust(s.small(), "damaged", "3"),
        "quantity",
        "Only 2 without a lot: write off from its lot, or count");
    assertEquals(before, stored(s));

    adjust(s.small(), "damaged", "2")
        .then()
        .statusCode(201)
        .body("level.onHand", is(8))
        .body("level.withoutLot", is(0))
        .body("movement.lotId", nullValue());
    refused(
        adjust(s.small(), "damaged", "1"),
        "quantity",
        "Nothing without a lot: write off from its lot, or count");
    assertEquals(List.of("A1 2027-02-20 8"), LotApi.lots(s.small()));
  }

  // Plan PI12, V2: more was delivered than the lots held.
  @Test
  @TestSecurity(
      user = "stock-adjust-lot-short",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-adjust-lot-short")})
  void nothingIsRemovedWhileThereIsLessThanNothingWithoutALot() throws SQLException {
    var s = byLot("stock-adjust-lot-short", "-3");
    refused(
        adjust(s.small(), "lost", "1"),
        "quantity",
        "Nothing without a lot: write off from its lot, or count");
  }

  // Plan PI15, A-K1
  @Test
  @TestSecurity(
      user = "stock-adjust-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-adjust-branch")})
  void stockIsAdjustedAtTheBranchNamedAndAtTheFirstWhenNoneIs() throws SQLException {
    var s = shop("stock-adjust-branch");
    long main;
    try (Connection c = source.getConnection()) {
      main = BranchFixtures.first(c, s.tenant());
    }
    String body = adjustment("received", "2", null, UUID.randomUUID());
    for (var answer :
        List.of(
            adjust(s.small(), StockApi.at(main, body)),
            adjust(s.small(), adjustment("received", "3", null, UUID.randomUUID()))))
      answer
          .then()
          .statusCode(201)
          .body("level.branchId", is((int) main))
          .body("movement.branchId", is((int) main));
    adjust(s.small(), StockApi.at(main, body))
        .then()
        .statusCode(200)
        .body("level.branchId", is((int) main))
        .body("level.onHand", is(45));
    assertEquals(List.of("received 2 42", "received 3 45"), movements(s.small()));
  }
}
