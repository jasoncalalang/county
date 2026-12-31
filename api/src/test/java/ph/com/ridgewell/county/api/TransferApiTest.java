package ph.com.ridgewell.county.api;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.path.json.JsonPath;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** Goods moved from one branch to another in one step (plan PI15, C-TR1 to C-TR6). */
@QuarkusTest
class TransferApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  /** A shop with 12 of the small tocino at its first branch and 3 at Cebu. */
  private record Two(StockShop shop, long main, long cebu) {
    static Two make(Connection c, String subject) throws SQLException {
      var shop = StockShop.make(c, subject);
      long main = BranchFixtures.first(c, shop.tenant());
      long cebu = BranchFixtures.cebu(c, shop.tenant());
      BranchFixtures.stock(c, main, shop.small(), "12");
      BranchFixtures.stock(c, cebu, shop.small(), "3");
      return new Two(shop, main, cebu);
    }
  }

  private Two two(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return Two.make(c, subject);
    }
  }

  // C-TR1
  @Test
  @TestSecurity(
      user = "transfer-owner",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-owner")})
  void whatLeavesOneBranchIsAtTheOtherAndBothMovementsNameTheTransfer() throws SQLException {
    var two = two("transfer-owner");
    var s = two.shop();
    var answer =
        TransferApi.send(
            TransferApi.body(
                    two.main(), two.cebu(), UUID.randomUUID(), TransferApi.line(s.small(), "5"))
                .replaceFirst("\\{", "{\"note\":\"  By van \","));
    answer
        .then()
        .statusCode(201)
        .body("id", notNullValue())
        .body("fromBranchId", is((int) two.main()))
        .body("toBranchId", is((int) two.cebu()))
        .body("note", is("By van"))
        .body("at", notNullValue())
        .body("actorRole", is("owner"))
        .body("lines.size()", is(1))
        .body("lines[0].variantId", is((int) s.small()))
        .body("lines[0].productName", is("Tocino"))
        .body("lines[0].variantLabel", is("250 g"))
        .body("lines[0].unitName", is("Pack"))
        .body("lines[0].quantity", is(5));
    try (Connection c = source.getConnection()) {
      assertEquals("7", BranchFixtures.onHand(c, two.main(), s.small()));
      assertEquals("8", BranchFixtures.onHand(c, two.cebu(), s.small()));
      long transfer = answer.jsonPath().getLong("id");
      assertEquals(
          List.of("transfer_out Main Tocino none -5 7", "transfer_in Cebu Tocino none 5 8"),
          TransferApi.moved(c, transfer));
      assertEquals(
          1L,
          TestSql.one(
                  c,
                  "SELECT count(DISTINCT m.actor_user_id) AS n FROM stock_movement m JOIN"
                      + " stock_transfer t ON t.id = m.transfer_id AND t.actor_user_id ="
                      + " m.actor_user_id AND t.at = m.at WHERE t.id = ?",
                  transfer)
              .get("n"));
    }
  }

  // C-TR1 and T10: who moved it is told.
  @Test
  @TestSecurity(
      user = "transfer-staff",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-staff")})
  void aStaffMembersTransferSaysItWasStaff() throws SQLException {
    Two two;
    try (Connection c = source.getConnection()) {
      two = Two.make(c, "transfer-staff-owner");
      TestSql.execute(
          c,
          "UPDATE app_user SET display_name = 'Liza' WHERE id = ?",
          TestOwners.addStaff(c, two.shop().tenant(), "transfer-staff"));
    }
    TransferApi.send(two.main(), two.cebu(), TransferApi.line(two.shop().small(), "12"))
        .then()
        .statusCode(201)
        .body("actorRole", is("staff"))
        .body("actorName", is("Liza"));
    try (Connection c = source.getConnection()) {
      assertEquals("0", BranchFixtures.onHand(c, two.main(), two.shop().small()));
      assertEquals("15", BranchFixtures.onHand(c, two.cebu(), two.shop().small()));
    }
  }

  /** The lots of a level by code, each as {@code "code expiry on-hand"}. */
  private static List<String> lots(Connection c, long level) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT code || ' ' || coalesce(expires_on::text, 'none') || ' ' || trim_scale(on_hand)"
                + " AS l FROM stock_lot WHERE level_id = ? ORDER BY id",
            level)
        .stream()
        .map(row -> (String) row.get("l"))
        .toList();
  }

  // C-TR2
  @Test
  @TestSecurity(
      user = "transfer-lot",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-lot")})
  void aLotIsAtTheOtherBranchUnderItsCodeAndExpiry() throws SQLException {
    var two = two("transfer-lot");
    var s = two.shop();
    long there;
    long lot;
    try (Connection c = source.getConnection()) {
      StockShop.lots(c, s.tocino());
      there = BranchFixtures.level(c, two.cebu(), s.small());
      lot =
          StockShop.lotAt(
              c, BranchFixtures.level(c, two.main(), s.small()), "A1", "2027-02-20", "10");
    }
    var answer =
        TransferApi.send(
            TransferApi.withLots(
                TransferApi.body(
                    two.main(), two.cebu(), UUID.randomUUID(), TransferApi.line(s.small(), "2")),
                TransferApi.lotLine(lot, "4")));
    answer
        .then()
        .statusCode(201)
        .body("lines.size()", is(2))
        .body("lines[0].quantity", is(2))
        .body("lines[0].lotId", nullValue())
        .body("lines[0].lotCode", is(""))
        .body("lines[0].expiresOn", nullValue())
        .body("lines[1].variantId", is((int) s.small()))
        .body("lines[1].productName", is("Tocino"))
        .body("lines[1].variantLabel", is("250 g"))
        .body("lines[1].unitName", is("Pack"))
        .body("lines[1].quantity", is(4))
        .body("lines[1].lotId", is((int) lot))
        .body("lines[1].lotCode", is("A1"))
        .body("lines[1].expiresOn", is("2027-02-20"));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("A1 2027-02-20 4"), lots(c, there));
      assertEquals(
          List.of(
              "transfer_out Main Tocino none -2 20",
              "transfer_in Cebu Tocino none 2 5",
              "transfer_out Main Tocino A1 -4 16",
              "transfer_in Cebu Tocino A1 4 9"),
          TransferApi.moved(c, answer.jsonPath().getLong("id")));
      assertEquals(
          List.of("A1 2027-02-20 6"),
          lots(c, BranchFixtures.level(c, two.main(), s.small())));
    }
  }

  // C-TR2
  @Test
  @TestSecurity(
      user = "transfer-lot-there",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-lot-there")})
  void aLotIsAddedToTheOneOfTheSameCodeAndExpiryAndToNoOther() throws SQLException {
    var two = two("transfer-lot-there");
    var s = two.shop();
    long there;
    long lot;
    try (Connection c = source.getConnection()) {
      StockShop.lots(c, s.tocino());
      long here = BranchFixtures.level(c, two.main(), s.small());
      there = BranchFixtures.level(c, two.cebu(), s.small());
      StockShop.lotAt(c, there, "A1", "2027-03-20", "1");
      StockShop.lotAt(c, there, "a1", "2027-02-20", "0");
      StockShop.lotAt(c, there, "A1", null, "1");
      lot = StockShop.lotAt(c, here, "A1", "2027-02-20", "10");
    }
    TransferApi.sendLots(two.main(), two.cebu(), TransferApi.lotLine(lot, "10"))
        .then()
        .statusCode(201);
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("A1 2027-03-20 1", "a1 2027-02-20 10", "A1 none 1"), lots(c, there));
    }
  }

  // C-TR2: goods are also gathered in one place to be written off.
  @Test
  @TestSecurity(
      user = "transfer-expired",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-expired")})
  void anExpiredLotGoesToo() throws SQLException {
    clock.pin(manila("2027-02-14T10:00:00"));
    var two = two("transfer-expired");
    var s = two.shop();
    long lot;
    try (Connection c = source.getConnection()) {
      StockShop.lots(c, s.tocino());
      lot =
          StockShop.lotAt(
              c, BranchFixtures.level(c, two.main(), s.small()), "B7", "2027-02-13", "6");
    }
    LotApi.lot(lot).then().statusCode(200).body("expired", is(true));
    TransferApi.sendLots(two.main(), two.cebu(), TransferApi.lotLine(lot, "6"))
        .then()
        .statusCode(201)
        .body("lines[0].lotCode", is("B7"))
        .body("lines[0].expiresOn", is("2027-02-13"));
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("B7 2027-02-13 6"), lots(c, BranchFixtures.level(c, two.cebu(), s.small())));
      assertEquals(
          List.of("B7 2027-02-13 0"), lots(c, BranchFixtures.level(c, two.main(), s.small())));
    }
  }

  // C-TR1: what is promised is not set apart.
  @Test
  @TestSecurity(
      user = "transfer-promised",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-promised")})
  void whatAConfirmedOrderHoldsGoesTooAndTheBranchIsThenShort() throws SQLException {
    var two = two("transfer-promised");
    var s = two.shop();
    try (Connection c = source.getConnection()) {
      s.order(c, "confirmed", StockShop.line(s.smallPack(), "12"));
    }
    String main = "?branchId=" + two.main();
    assertEquals(
        List.of("250 g 12 12 0", "500 g 0 0 0"),
        StockApi.figures(StockApi.ofProduct(s.tocino(), main)));
    TransferApi.send(two.main(), two.cebu(), TransferApi.line(s.small(), "12"))
        .then()
        .statusCode(201);
    assertEquals(
        List.of("250 g 0 12 -12", "500 g 0 0 0"),
        StockApi.figures(StockApi.ofProduct(s.tocino(), main)));
    assertEquals(
        List.of("250 g 15 0 15", "500 g 0 0 0"),
        StockApi.figures(StockApi.ofProduct(s.tocino(), "?branchId=" + two.cebu())));
  }

  // C-TR5
  @Test
  @TestSecurity(
      user = "transfer-replay",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-replay")})
  void theSameTransferAgainIsAnsweredWithTheFirstWhateverBecameOfTheStock() throws SQLException {
    var two = two("transfer-replay");
    var s = two.shop();
    long lot;
    try (Connection c = source.getConnection()) {
      BranchFixtures.stock(c, two.main(), s.loose(), "7");
      StockShop.lots(c, s.tocino());
      lot = StockShop.lotAt(c, BranchFixtures.level(c, two.main(), s.small()), "A1", null, "4");
    }
    UUID key = UUID.randomUUID();
    String body =
        TransferApi.withLots(
                TransferApi.body(
                    two.main(),
                    two.cebu(),
                    key,
                    TransferApi.line(s.small(), "12"),
                    TransferApi.line(s.loose(), "1.5")),
                TransferApi.lotLine(lot, "4"))
            .replaceFirst("\\{", "{\"note\":\"By van\",");
    String first = TransferApi.send(body).then().statusCode(201).extract().asString();
    // The goods are gone, the branch they went to is closed, and one product is not tracked.
    List<Object> before;
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE product SET stock_tracked = false WHERE id = ?", s.longganisa());
      BranchFixtures.close(c, two.cebu());
      before = TransferApi.stored(c, s);
    }
    String reworded =
        TransferApi.withLots(
                TransferApi.body(
                    two.main(),
                    two.cebu(),
                    key,
                    TransferApi.line(s.loose(), "1.50"),
                    TransferApi.line(s.small(), "12.0")),
                TransferApi.lotLine(lot, "4"))
            .replaceFirst("\\{", "{\"note\":\" By van \",");
    for (String again : List.of(body, reworded))
      assertEquals(first, TransferApi.send(again).then().statusCode(200).extract().asString());
    try (Connection c = source.getConnection()) {
      assertEquals(before, TransferApi.stored(c, s));
    }
  }

  // C-TR5
  @Test
  @TestSecurity(
      user = "transfer-key",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-key")})
  void aKeyThatMadeAnotherTransferIsRefusedAndTellsNothingOfIt() throws SQLException {
    var two = two("transfer-key");
    var s = two.shop();
    long davao;
    long lot;
    try (Connection c = source.getConnection()) {
      davao = BranchFixtures.open(c, s.tenant(), List.of("Davao")).getFirst();
      BranchFixtures.stock(c, two.main(), s.large(), "12");
      StockShop.lots(c, s.tocino());
      lot = StockShop.lotAt(c, BranchFixtures.level(c, two.main(), s.small()), "A1", null, "5");
    }
    UUID key = UUID.randomUUID();
    String line = TransferApi.line(s.small(), "2");
    TransferApi.send(TransferApi.body(two.main(), two.cebu(), key, line)).then().statusCode(201);
    List<Object> before;
    try (Connection c = source.getConnection()) {
      before = TransferApi.stored(c, s);
    }
    for (String other :
        List.of(
            TransferApi.body(two.main(), two.cebu(), key, TransferApi.line(s.small(), "3")),
            TransferApi.body(two.main(), two.cebu(), key, TransferApi.line(s.large(), "2")),
            TransferApi.body(
                two.main(), two.cebu(), key, line, TransferApi.line(s.large(), "2")),
            TransferApi.withLots(
                TransferApi.body(two.main(), two.cebu(), key), TransferApi.lotLine(lot, "2")),
            TransferApi.body(two.main(), davao, key, line),
            TransferApi.body(two.cebu(), two.main(), key, line),
            TransferApi.body(two.main(), two.cebu(), key, line)
                .replaceFirst("\\{", "{\"note\":\"By van\",")))
      TransferApi.send(other)
          .then()
          .statusCode(409)
          .body("detail", is("Idempotency key already used"))
          .body("lines", nullValue());
    try (Connection c = source.getConnection()) {
      assertEquals(before, TransferApi.stored(c, s));
    }
  }

  // C-TR6
  @Test
  @TestSecurity(
      user = "transfer-pages",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-pages")})
  void theTransfersComeNewestFirstOnceEachWithTheirLines() throws SQLException {
    var two = two("transfer-pages");
    var s = two.shop();
    long lot;
    try (Connection c = source.getConnection()) {
      BranchFixtures.stock(c, two.main(), s.loose(), "7");
      StockShop.lots(c, s.tocino());
      lot =
          StockShop.lotAt(
              c, BranchFixtures.level(c, two.main(), s.small()), "A1", "2027-02-20", "4");
      // Another business's, which no page has.
      var other = Two.make(c, "transfer-pages-" + UUID.randomUUID());
      TestSql.execute(
          c,
          "INSERT INTO stock_transfer(tenant_id,from_branch_id,to_branch_id,actor_user_id,at,"
              + "idempotency_key) SELECT id, ?, ?, owner_user_id, now(), ? FROM business WHERE id"
              + " = ?",
          other.main(),
          other.cebu(),
          UUID.randomUUID(),
          other.shop().tenant());
    }
    List<String> made = new ArrayList<>();
    for (String body :
        List.of(
            TransferApi.body(
                two.main(),
                two.cebu(),
                UUID.randomUUID(),
                TransferApi.line(s.small(), "2"),
                TransferApi.line(s.loose(), "1.5")),
            TransferApi.body(
                two.cebu(), two.main(), UUID.randomUUID(), TransferApi.line(s.small(), "1")),
            TransferApi.withLots(
                TransferApi.body(two.main(), two.cebu(), UUID.randomUUID()),
                TransferApi.lotLine(lot, "3"))))
      made.addFirst(TransferApi.send(body).then().statusCode(201).extract().asString());
    try (Connection c = source.getConnection()) {
      // What is closed or not tracked now went all the same.
      BranchFixtures.close(c, two.cebu());
      TestSql.execute(c, "UPDATE product SET stock_tracked = false WHERE id = ?", s.longganisa());
    }
    var newest = TransferApi.page("?limit=2");
    String after = newest.then().statusCode(200).extract().path("nextCursor");
    assertEquals(items(made.subList(0, 2)), newest.jsonPath().getList("items"));
    assertEquals(
        "[\"t\"," + newest.jsonPath().getLong("items[1].id") + "]",
        new String(Base64.getUrlDecoder().decode(after), UTF_8));
    var last = TransferApi.page("?limit=2&after=" + after);
    last.then().statusCode(200).body("nextCursor", nullValue());
    assertEquals(items(made.subList(2, 3)), last.jsonPath().getList("items"));
  }

  private static List<Object> items(List<String> answers) {
    return answers.stream().map(answer -> JsonPath.from(answer).<Object>get()).toList();
  }

  // C-TR6
  @Test
  @TestSecurity(
      user = "transfer-none",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-none")})
  void aBusinessThatMovedNothingHasNoTransfer() throws SQLException {
    two("transfer-none");
    TransferApi.page("")
        .then()
        .statusCode(200)
        .body("items", empty())
        .body("nextCursor", nullValue());
  }

  // C-TR6
  @Test
  @TestSecurity(
      user = "transfer-history",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "transfer-history")})
  void aTransferIsInTheHistoryOfBothBranches() throws SQLException {
    var two = two("transfer-history");
    long small = two.shop().small();
    TransferApi.send(two.main(), two.cebu(), TransferApi.line(small, "5"))
        .then()
        .statusCode(201);
    StockApi.movements(small, "?branchId=" + two.main())
        .then()
        .body("items.reason", contains("transfer_out"))
        .body("items.change", contains(-5))
        .body("items.onHandAfter", contains(7));
    StockApi.movements(small, "?branchId=" + two.cebu())
        .then()
        .body("items.reason", contains("transfer_in"))
        .body("items.change", contains(5))
        .body("items.onHandAfter", contains(8));
  }
}
