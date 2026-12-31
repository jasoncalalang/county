package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;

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
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/**
 * The branch a reseller is at (plan PI15, B-RB1 to B-RB3). It is Monday morning: Main delivers the
 * next day, and Cebu, which delivers on weekends, on Saturday.
 */
@QuarkusTest
class ResellerBranchApiTest {
  private static final String TUESDAY = "2026-11-17";
  private static final String SATURDAY = "2026-11-21";

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @BeforeEach
  void pinClock() {
    clock.pin(manila("2026-11-16T10:00:00"));
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  /** A shop with Rosa and Ben at Main, which has 10 of the 250 g; Cebu has this many. */
  private record Two(StockShop shop, long main, long cebu) {}

  private Two two(String subject, String atCebu) throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = StockShop.make(c, subject);
      long main = BranchFixtures.first(c, s.tenant());
      long cebu = BranchFixtures.cebu(c, s.tenant());
      BranchFixtures.stock(c, main, s.small(), "10");
      BranchFixtures.stock(c, cebu, s.small(), atCebu);
      return new Two(s, main, cebu);
    }
  }

  /** Rosa's order of so many packs. */
  private static Response place(StockShop s, int packs) {
    return ClockFixtures.json()
        .body(
            "{\"lines\":[{\"sellingUnitId\":"
                + s.smallPack()
                + ",\"quantity\":"
                + packs
                + "}],\"idempotencyKey\":\""
                + UUID.randomUUID()
                + "\"}")
        .post("/api/order/" + s.rosaToken() + "/orders");
  }

  private static String promised(StockShop s) {
    return given().basePath("").get("/api/order/" + s.rosaToken()).path("deliveryDate");
  }

  private long branchOf(String table, long id) throws SQLException {
    try (Connection c = source.getConnection()) {
      return BranchFixtures.branchOf(c, table, id);
    }
  }

  // B-RB1
  @Test
  @TestSecurity(
      user = "reseller-moves",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "reseller-moves")})
  void aMovedResellerBuysFromTheNewBranchAndWhatIsOpenStaysAtTheOld() throws SQLException {
    var at = two("reseller-moves", "5");
    var s = at.shop();
    assertEquals(TUESDAY, promised(s));
    long open = place(s, 2).then().statusCode(201).extract().jsonPath().getLong("id");
    BranchApi.move(s.rosa(), at.cebu())
        .then()
        .statusCode(200)
        .body("id", is((int) s.rosa()))
        .body("name", is("Rosa"))
        .body("token", is(s.rosaToken()));
    assertEquals(at.cebu(), branchOf("reseller", s.rosa()));
    assertEquals(SATURDAY, promised(s));
    var next =
        place(s, 3).then().statusCode(201).body("deliveryDate", is(SATURDAY)).extract().jsonPath();
    assertEquals(at.cebu(), branchOf("sales_order", next.getLong("id")));
    assertEquals(at.main(), branchOf("sales_order", open));
    assertEquals(
        List.of("250 g 10 2 8", "250 g 5 3 2", "500 g 0 0 0", "500 g 0 0 0"),
        StockApi.figures(StockApi.ofProduct(s.tocino())));
    StockApi.onOrder(open, "confirm").then().statusCode(200);
    StockApi.onOrder(open, "deliver").then().statusCode(200);
    try (Connection c = source.getConnection()) {
      assertEquals("8", BranchFixtures.onHand(c, at.main(), s.small()));
      assertEquals("5", BranchFixtures.onHand(c, at.cebu(), s.small()));
      var entry = AuditRows.only(c, s.tenant());
      assertEquals("reseller_branch_changed", entry.get("action"));
      assertEquals(s.rosa(), AuditRows.id(entry, "reseller_id"));
      assertEquals(
          List.of("branch Main -> Cebu"), AuditRows.changes(c, TestSql.id(entry)));
    }
  }

  // B-RB2, and B-V1 of the operation
  @Test
  @TestSecurity(
      user = "reseller-moves-nowhere",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "reseller-moves-nowhere")})
  void onlyAnOpenBranchIsMovedToAndTheSameOneChangesNothing() throws SQLException {
    var at = two("reseller-moves-nowhere", "5");
    long rosa = at.shop().rosa();
    BranchApi.move(rosa, at.main()).then().statusCode(200);
    Map<String, String> expected = new TreeMap<>();
    Map<String, String> answered = new TreeMap<>();
    for (String branch : List.of("null", "0", "-7340034", "\"x\"", "\"Cebuana\"", "\"\"", "1.5")) {
      expected.put(branch, "422 [branchId]");
      answered.put(branch, refused(BranchApi.move(rosa, branch)));
    }
    expected.put("none", "422 [branchId]");
    answered.put(
        "none",
        refused(ClockFixtures.json().body("{}").put("/api/resellers/" + rosa + "/branch")));
    try (Connection c = source.getConnection()) {
      BranchFixtures.close(c, at.cebu());
    }
    expected.put("closed", "422 [branchId]");
    var closed = BranchApi.move(rosa, at.cebu());
    answered.put("closed", refused(closed));
    assertEquals(expected, answered);
    closed.then().body("errors.branchId", is("This branch is closed"));
    try (Connection c = source.getConnection()) {
      assertEquals(at.main(), BranchFixtures.branchOf(c, "reseller", rosa));
      assertEquals(List.of(), AuditRows.entries(c, at.shop().tenant()));
    }
  }

  private static String refused(Response answer) {
    String body = answer.asString();
    Map<String, String> errors =
        answer.statusCode() == 422 ? answer.jsonPath().getMap("errors") : Map.of();
    return answer.statusCode()
        + " "
        + errors.keySet()
        + (body.contains("Cebuana") || body.contains("7340034") ? " repeated" : "");
  }

  // B-RB3
  @Test
  @TestSecurity(
      user = "reseller-moves-quote",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "reseller-moves-quote")})
  void aQuoteAcceptedAfterTheMoveIsAnOrderOfTheNewBranchAndItsStock() throws SQLException {
    var at = two("reseller-moves-quote", "2");
    var s = at.shop();
    long quote =
        SellingUnitQuoteApiTest.create(
                s.rosa(), "{\"sellingUnitId\":" + s.smallPack() + ",\"quantity\":3}")
            .then()
            .statusCode(201)
            .body("deliveryDate", is(TUESDAY))
            .extract()
            .jsonPath()
            .getLong("id");
    given().basePath("").post("/api/quotes/" + quote + "/send").then().statusCode(200);
    BranchApi.move(s.rosa(), at.cebu()).then().statusCode(200);
    accept(s, quote).then().statusCode(422);
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("next 1"), s.orderBook(c));
      BranchFixtures.stock(c, at.cebu(), s.small(), "3");
    }
    long order =
        accept(s, quote)
            .then()
            .statusCode(201)
            .body("deliveryDate", is(SATURDAY))
            .extract()
            .jsonPath()
            .getLong("id");
    assertEquals(at.cebu(), branchOf("sales_order", order));
  }

  private static Response accept(StockShop s, long quote) {
    return ClockFixtures.json()
        .body("{\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}")
        .post("/api/order/" + s.rosaToken() + "/quotes/" + quote + "/accept");
  }
}
