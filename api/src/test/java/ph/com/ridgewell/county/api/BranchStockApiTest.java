package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.by;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.place;
import static ph.com.ridgewell.county.api.StockPlacementApiTest.refused;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.LongFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** What is done to the stock of one branch and leaves the others (plan PI15, B-ST2 to B-ST7). */
@QuarkusTest
class BranchStockApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private static Map<String, String> errors(Response answer) {
    return answer.statusCode() == 422 ? answer.jsonPath().getMap("errors") : Map.of();
  }

  // B-ST2
  @Test
  @TestSecurity(
      user = "stock-nowhere",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-nowhere")})
  void everyWriteOfTheStockSaysWhere() throws SQLException {
    BranchWrites writes;
    List<Object> before;
    try (Connection c = source.getConnection()) {
      writes = BranchWrites.make(c, "stock-nowhere");
      before = writes.stored(c);
    }
    Map<String, String> expected = new TreeMap<>();
    Map<String, String> answered = new TreeMap<>();
    for (var write : writes.ofStock()) {
      Map<String, Response> sent = new LinkedHashMap<>();
      sent.put("left out", write.sendWithoutBranch());
      sent.put("null", write.send("null"));
      sent.forEach(
          (how, answer) -> {
            expected.put(write.name() + " " + how, "422 [" + write.field() + "]");
            answered.put(
                write.name() + " " + how, answer.statusCode() + " " + errors(answer).keySet());
          });
    }
    assertEquals(expected, answered);
    try (Connection c = source.getConnection()) {
      assertEquals(before, writes.stored(c));
    }
  }

  // B-ST2
  @Test
  @TestSecurity(
      user = "stock-at-cebu",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-at-cebu")})
  void aMoveIsOfTheNamedBranchAndSoIsTheRowItAnswersOnAReplayToo() throws SQLException {
    StockShop s;
    long main;
    long cebu;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "stock-at-cebu");
      main = BranchFixtures.first(c, s.tenant());
      cebu = BranchFixtures.cebu(c, s.tenant());
      BranchFixtures.stock(c, main, s.loose(), "50");
      BranchFixtures.stock(c, cebu, s.loose(), "2");
    }
    String body =
        StockApi.at(cebu, StockApi.adjustment("received", "3", null, UUID.randomUUID()));
    for (int status : new int[] {201, 200})
      StockApi.adjust(s.loose(), body)
          .then()
          .statusCode(status)
          .body("level.branchId", is((int) cebu))
          .body("level.onHand", is(5))
          .body("movement.branchId", is((int) cebu));
    StockApi.count(
            s.loose(),
            StockApi.at(cebu, StockApi.counted("4", "5", null, UUID.randomUUID())))
        .then()
        .statusCode(201)
        .body("level.branchId", is((int) cebu))
        .body("level.onHand", is(4));
    StockApi.reorder(s.loose(), StockApi.at(cebu, "{\"reorderPoint\":9}"))
        .then()
        .statusCode(200)
        .body("branchId", is((int) cebu))
        .body("low", is(true));
    try (Connection c = source.getConnection()) {
      assertEquals("50", BranchFixtures.onHand(c, main, s.loose()));
      assertEquals("4", BranchFixtures.onHand(c, cebu, s.loose()));
      assertEquals(
          List.of(Map.of("branch_id", cebu)),
          TestSql.rows(
              c,
              "SELECT DISTINCT branch_id FROM stock_movement WHERE tenant_id = ?",
              s.tenant()));
      assertEquals(
          List.of(Map.of("branch_id", cebu)),
          TestSql.rows(
              c,
              "SELECT branch_id FROM stock_level WHERE tenant_id = ? AND reorder_point IS NOT NULL",
              s.tenant()));
    }
  }

  // B-ST7
  @Test
  @TestSecurity(
      user = "stock-one-key",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-one-key")})
  void aKeyIsOfTheBranchItMovedAndOfNoOther() throws SQLException {
    StockShop s;
    long main;
    long cebu;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "stock-one-key");
      main = BranchFixtures.first(c, s.tenant());
      cebu = BranchFixtures.cebu(c, s.tenant());
      for (long branch : new long[] {main, cebu}) {
        BranchFixtures.stock(c, branch, s.loose(), "7");
        BranchFixtures.stock(c, branch, s.small(), "40");
      }
      StockShop.lots(c, s.tocino());
    }
    Map<String, LongFunction<Response>> sent = new LinkedHashMap<>();
    var adjusted = StockApi.adjustment("received", "2", null, UUID.randomUUID());
    sent.put("adjust", at -> StockApi.adjust(s.loose(), StockApi.at(at, adjusted)));
    var counted = StockApi.counted("5", "9", null, UUID.randomUUID());
    sent.put("count", at -> StockApi.count(s.loose(), StockApi.at(at, counted)));
    var received = LotApi.receipt("received", "2", "A1", null, null, UUID.randomUUID());
    sent.put("receive into a lot", at -> LotApi.receive(s.small(), StockApi.at(at, received)));
    var sorted = LotApi.sorting("3", "A1", null, null, UUID.randomUUID());
    sent.put("sort", at -> LotApi.sort(s.small(), StockApi.at(at, sorted)));
    var made = ProductionApi.made(s.loose(), "2");
    sent.put("made", at -> ProductionApi.record(StockApi.at(at, made)));
    Map<String, String> expected = new LinkedHashMap<>();
    Map<String, String> answered = new LinkedHashMap<>();
    for (var write : sent.entrySet()) {
      expected.put(write.getKey(), "201, 409 Idempotency key already used, 200");
      int first = write.getValue().apply(main).statusCode();
      List<Object> before = stored(s);
      var other = write.getValue().apply(cebu);
      String said = other.statusCode() == 409 ? other.path("detail") : "";
      answered.put(
          write.getKey(),
          first
              + ", "
              + other.statusCode()
              + " "
              + said
              + ", "
              + write.getValue().apply(main).statusCode());
      assertEquals(before, stored(s), write.getKey());
    }
    assertEquals(expected, answered);
  }

  private List<Object> stored(StockShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return ProductionApi.stored(c, s);
    }
  }

  /** A shop where Rosa buys from Main and Ben from Cebu. */
  private record Two(StockShop shop, long main, long cebu) {}

  /** The same with this much of the 250 g at each. */
  private Two two(String subject, String atMain, String atCebu) throws SQLException {
    clock.pin(manila("2026-11-16T10:00:00"));
    try (Connection c = source.getConnection()) {
      var s = StockShop.make(c, subject);
      long main = BranchFixtures.first(c, s.tenant());
      long cebu = BranchFixtures.cebu(c, s.tenant());
      BranchFixtures.move(c, s.ben(), cebu);
      BranchFixtures.stock(c, main, s.small(), atMain);
      BranchFixtures.stock(c, cebu, s.small(), atCebu);
      return new Two(s, main, cebu);
    }
  }

  private static long placed(String token, StockShop s, String packs) {
    return place(token, by(s.smallPack(), packs))
        .then()
        .statusCode(201)
        .extract()
        .jsonPath()
        .getLong("id");
  }

  // B-ST3
  @Test
  @TestSecurity(
      user = "stock-gate-two",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-gate-two")})
  void anOrderIsForTheGoodsOfItsOwnBranch() throws SQLException {
    var s = two("stock-gate-two", "50", "2").shop();
    refused(
        place(s.benToken(), by(s.smallPack(), "3")),
        Map.of("lines[0].quantity", "Only 2 Pack of Tocino 250 g left"));
    placed(s.rosaToken(), s, "3");
    placed(s.benToken(), s, "2");
  }

  // B-ST3
  @Test
  @TestSecurity(
      user = "stock-gate-expired",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-gate-expired")})
  void whatExpiredAtOneBranchIsNotLessAtTheOther() throws SQLException {
    var at = two("stock-gate-expired", "10", "0");
    var s = at.shop();
    try (Connection c = source.getConnection()) {
      StockShop.lots(c, s.tocino());
      StockShop.lotAt(
          c, BranchFixtures.level(c, at.cebu(), s.small()), "B7", "2026-11-15", "5");
      TestSql.execute(
          c, "UPDATE stock_level SET reorder_point = 9 WHERE variant_id = ?", s.small());
    }
    StockApi.list("?branchId=" + at.main())
        .then()
        .statusCode(200)
        .body("items.findAll { it.id == " + s.small() + " }.expired", contains(0))
        .body("items.findAll { it.id == " + s.small() + " }.available", contains(10))
        .body("items.findAll { it.id == " + s.small() + " }.low", contains(false));
    StockApi.list("?low=true").then().statusCode(200).body("items.branchId", contains((int) at.cebu()));
    refused(
        place(s.benToken(), by(s.smallPack(), "1")),
        Map.of("lines[0].quantity", "Tocino 250 g is out of stock"));
    placed(s.rosaToken(), s, "10");
  }

  // B-ST4
  @Test
  @TestSecurity(
      user = "stock-promised-two",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-promised-two")})
  void whatIsPromisedIsOfTheBranchOfTheOrder() throws SQLException {
    var at = two("stock-promised-two", "50", "20");
    var s = at.shop();
    long rosas = placed(s.rosaToken(), s, "3");
    long bens = placed(s.benToken(), s, "4");
    assertEquals(
        List.of("250 g 50 3 47", "250 g 20 4 16", "500 g 0 0 0", "500 g 0 0 0"),
        StockApi.figures(StockApi.ofProduct(s.tocino())));
    for (var of : Map.of(at.main(), rosas, at.cebu(), bens).entrySet())
      StockApi.openOrders(s.small(), "?branchId=" + of.getKey())
          .then()
          .statusCode(200)
          .body("items.orderId", contains(of.getValue().intValue()));
  }

  // B-ST5
  @Test
  @TestSecurity(
      user = "stock-delivers-from",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "stock-delivers-from")})
  void anOrderIsDeliveredFromWhereItWasPlaced() throws SQLException {
    var at = two("stock-delivers-from", "50", "20");
    var s = at.shop();
    long order = placed(s.rosaToken(), s, "3");
    BranchApi.move(s.rosa(), at.cebu()).then().statusCode(200);
    StockApi.onOrder(order, "confirm").then().statusCode(200);
    StockApi.onOrder(order, "deliver").then().statusCode(200);
    try (Connection c = source.getConnection()) {
      assertEquals("47", BranchFixtures.onHand(c, at.main(), s.small()));
      assertEquals("20", BranchFixtures.onHand(c, at.cebu(), s.small()));
    }
  }
}
