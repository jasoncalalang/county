package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/**
 * Ordering with two branches (plan PI15, A-O1, A-O2 and A-T1): an order is its reseller's
 * branch's, whatever the request says. No release adds a second branch yet, so it is written by
 * SQL: Rosa is at Cebu, which delivers on weekends, and Ben where the business began.
 */
@QuarkusTest
class BranchOrderingApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private record Two(DiscrepancyFixtures.Shop shop, long main, long cebu) {
    String rosa() {
      return shop.rosaToken();
    }

    String ben() {
      return shop.benToken();
    }

    String line() {
      return "{" + CatalogFixtures.baseOf(shop.ham()) + ",\"quantity\":1}";
    }
  }

  private Two two(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = DiscrepancyFixtures.shop(c, subject);
      long cebu = BranchFixtures.cebu(c, s.tenant());
      BranchFixtures.move(c, s.rosa(), cebu);
      return new Two(s, BranchFixtures.first(c, s.tenant()), cebu);
    }
  }

  private void isAt(long branch, long order) throws SQLException {
    try (Connection c = source.getConnection()) {
      assertEquals(branch, BranchFixtures.branchOf(c, "sales_order", order));
    }
  }

  private static final String MONDAY = "2026-11-16T10:00:00";
  private static final String TUESDAY = "2026-11-17";
  private static final String SATURDAY = "2026-11-21";

  /** An order by the reseller of a link, of one line, with more in its body. */
  private static JsonPath placed(String token, String line, String more) {
    return ClockFixtures.json()
        .body(
            "{\"lines\":[" + line + "],\"idempotencyKey\":\"" + UUID.randomUUID() + "\"" + more
                + "}")
        .post("/api/order/" + token + "/orders")
        .then()
        .statusCode(201)
        .extract()
        .jsonPath();
  }

  private static String deliveryDate(String token) {
    return given()
        .basePath("")
        .get("/api/order/" + token)
        .then()
        .statusCode(200)
        .extract()
        .path("deliveryDate");
  }

  // A-O1, and A-T1: the dates
  @Test
  void anOrderIsAtItsResellersBranchAndDatedByIt() throws SQLException {
    var s = two("branch-order");
    clock.pin(manila(MONDAY));
    assertEquals(SATURDAY, deliveryDate(s.rosa()));
    assertEquals(TUESDAY, deliveryDate(s.ben()));
    var atCebu = placed(s.rosa(), s.line(), "");
    var atMain = placed(s.ben(), s.line(), "");
    assertEquals(SATURDAY, atCebu.getString("deliveryDate"));
    assertEquals(TUESDAY, atMain.getString("deliveryDate"));
    isAt(s.cebu(), atCebu.getLong("id"));
    isAt(s.main(), atMain.getLong("id"));
  }

  // A-O1: made while Rosa was at the first branch, and accepted after she moved.
  @Test
  @TestSecurity(
      user = "branch-quote",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-quote")})
  void theOrderOfAnAcceptedQuoteIsAtTheBranchTheResellerIsAtThen() throws SQLException {
    var s = two("branch-quote");
    clock.pin(manila(MONDAY));
    try (Connection c = source.getConnection()) {
      BranchFixtures.move(c, s.shop().rosa(), s.main());
    }
    int quote =
        SellingUnitQuoteApiTest.create(s.shop().rosa(), s.line())
            .then()
            .statusCode(201)
            .body("deliveryDate", is(TUESDAY))
            .extract()
            .path("id");
    given().basePath("").post("/api/quotes/" + quote + "/send").then().statusCode(200);
    try (Connection c = source.getConnection()) {
      BranchFixtures.move(c, s.shop().rosa(), s.cebu());
    }
    SellingUnitQuoteApiTest.create(s.shop().rosa(), s.line())
        .then()
        .statusCode(201)
        .body("deliveryDate", is(SATURDAY));
    // A-O2: what the request says of a branch is not read.
    long order =
        ClockFixtures.json()
            .body(
                "{\"idempotencyKey\":\"" + UUID.randomUUID() + "\",\"branchId\":" + s.main() + "}")
            .post("/api/order/" + s.rosa() + "/quotes/" + quote + "/accept")
            .then()
            .statusCode(201)
            .body("deliveryDate", is(SATURDAY))
            .extract()
            .jsonPath()
            .getLong("id");
    isAt(s.cebu(), order);
  }

  // A-O2
  @Test
  void aResellerNeitherChoosesABranchNorReadsOfOne() throws SQLException {
    var s = two("branch-reseller");
    long order = placed(s.rosa(), s.line(), ",\"branchId\":" + s.main()).getLong("id");
    isAt(s.cebu(), order);
    placed(s.ben(), s.line(), "");
    String list = given().basePath("").get("/api/order/" + s.rosa()).asString();
    assertFalse(list.contains("Cebu") || list.toLowerCase().contains("branch"), list);
    assertEquals(
        given().basePath("").get("/api/order/" + s.ben()).jsonPath().getMap("$").keySet(),
        JsonPath.from(list).getMap("$").keySet());
  }

  @Test
  @TestSecurity(
      user = "branch-reseller-days",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-reseller-days")})
  void aResellersDaysAreAmongThoseOfTheirBranchAndANewOneIsAtTheFirst() throws SQLException {
    var s = two("branch-reseller-days");
    try (Connection c = source.getConnection()) {
      BranchFixtures.calendar(c, s.main(), "16:00", "{1,2}");
    }
    ResellerDeliveryDaysApiTest.saveDays(s.shop().rosa(), "[6]")
        .then()
        .statusCode(200)
        .body("deliveryDays", contains(6));
    ResellerDeliveryDaysApiTest.saveDays(s.shop().rosa(), "[1]").then().statusCode(422);
    ResellerDeliveryDaysApiTest.saveDays(s.shop().ben(), "[6]").then().statusCode(422);
    long lito =
        ClockFixtures.json()
            .body("{\"name\":\"Lito\",\"mobile\":\"+639171234569\"}")
            .post("/api/resellers")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    ClockFixtures.json()
        .body(
            "{\"rows\":[{\"name\":\"Mila\",\"mobile\":\"+639171234570\"}],\"idempotencyKey\":\""
                + UUID.randomUUID()
                + "\"}")
        .post("/api/imports/resellers")
        .then()
        .statusCode(201);
    try (Connection c = source.getConnection()) {
      assertEquals(s.main(), BranchFixtures.branchOf(c, "reseller", lito));
      long mila =
          TestSql.id(
              TestSql.one(
                  c,
                  "SELECT id FROM reseller WHERE tenant_id = ? AND name = 'Mila'",
                  s.shop().tenant()));
      assertEquals(s.main(), BranchFixtures.branchOf(c, "reseller", mila));
    }
  }

  // A-T1: Rosa's order at Cebu holds nothing at Main, where Ben buys.
  @Test
  @TestSecurity(
      user = "branch-committed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-committed")})
  void whatAnOrderHoldsIsOfItsBranchAlone() throws SQLException {
    StockShop s;
    long main;
    long cebu;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "branch-committed");
      main = BranchFixtures.first(c, s.tenant());
      cebu = BranchFixtures.cebu(c, s.tenant());
      BranchFixtures.move(c, s.rosa(), cebu);
      s.order(c, s.rosa(), 1, "placed", StockShop.line(s.putoPack(), "3"));
      s.order(c, s.ben(), 1, "confirmed", StockShop.line(s.putoPack(), "1"));
      TestSql.execute(c, "UPDATE business SET next_order_number = 3 WHERE id = ?", s.tenant());
    }
    assertEquals(
        List.of(" 0 1 -1", " 0 3 -3"), StockApi.figures(StockApi.ofProduct(s.puto())));
    StockApi.start(
            s.puto(),
            StockApi.at(main, StockApi.opening(s.plain(), "5", "1")),
            StockApi.at(cebu, StockApi.opening(s.plain(), "5", "3")))
        .then()
        .statusCode(200);
    StockApi.reorder(s.plain(), StockApi.at(main, "{\"reorderPoint\":3}"))
        .then()
        .statusCode(200);
    assertEquals(List.of(), StockApi.page(StockApi.list("?low=true")));
    placed(s.benToken(), "{\"sellingUnitId\":" + s.putoPack() + ",\"quantity\":4}", "");
    assertEquals(List.of(" 5 5 0"), StockApi.page(StockApi.list("?low=true")));
  }

  // A-T1: an order due on the same closed date at each branch.
  @Test
  @TestSecurity(
      user = "branch-closed-date",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-closed-date")})
  void theCalendarCountsTheOrdersOfItsBranchAlone() throws SQLException {
    var s = two("branch-closed-date");
    clock.pin(manila(MONDAY));
    try (Connection c = source.getConnection()) {
      BranchFixtures.calendar(c, s.cebu(), "16:00", "{2}");
    }
    assertEquals(TUESDAY, placed(s.rosa(), s.line(), "").getString("deliveryDate"));
    assertEquals(TUESDAY, placed(s.ben(), s.line(), "").getString("deliveryDate"));
    ClockFixtures.json()
        .body("{\"label\":\"\"}")
        .put(DeliveryCalendarApiTest.BLACKOUTS + TUESDAY)
        .then()
        .statusCode(200)
        .body("blackouts.openOrders", contains(1));
  }
}
