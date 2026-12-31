package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.ValidatableResponse;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** The settings and the delivery calendar of each branch (plan PI15, B-CAL1 and B-CAL2). */
@QuarkusTest
class BranchCalendarApiTest {
  private static final String TUESDAY = "2026-11-17";
  private static final String WEDNESDAY = "2026-11-18";
  private static final String THURSDAY = "2026-11-19";

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  /** A day the calendar takes, for the tests that run at the time it is. */
  static String inAMonth() {
    return LocalDate.now().plusDays(30).toString();
  }

  /** The business, its branches and their calendars and the entries of it, as text. */
  static List<String> stored(Connection c, long tenant) throws SQLException {
    List<String> stored = new ArrayList<>();
    for (String table :
        List.of("business", "branch", "cutoff_override", "delivery_blackout", "audit_entry"))
      for (var row :
          TestSql.rows(
              c,
              "SELECT t::text AS r FROM "
                  + table
                  + " t WHERE "
                  + (table.equals("business") ? "id" : "tenant_id")
                  + " = ? ORDER BY id",
              tenant)) stored.add((String) row.get("r"));
    return stored;
  }

  private static String at(long branch) {
    return "?branchId=" + branch;
  }

  private static ValidatableResponse get(String path) {
    return given().basePath("").get("/api/" + path).then().statusCode(200);
  }

  private static ValidatableResponse put(String path, String body) {
    return ClockFixtures.json().body(body).put("/api/" + path).then().statusCode(200);
  }

  private record Two(DiscrepancyFixtures.Shop shop, long main, long cebu) {}

  /** Rosa buys at Cebu and Ben at Main. */
  private Two two(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = DiscrepancyFixtures.shop(c, subject);
      long cebu = BranchFixtures.cebu(c, s.tenant());
      BranchFixtures.move(c, s.rosa(), cebu);
      return new Two(s, BranchFixtures.first(c, s.tenant()), cebu);
    }
  }

  private static final String CALENDAR = "settings/delivery-calendar";

  // B-CAL1
  @Test
  @TestSecurity(
      user = "branch-calendar",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-calendar")})
  void theCalendarIsReadAndChangedOfTheNamedBranchAlone() throws SQLException {
    clock.pin(manila("2026-11-16T10:00:00"));
    var s = two("branch-calendar");
    String of = at(s.cebu());
    put(CALENDAR + "/cutoffs" + of, "{\"cutoffs\":[{\"day\":5,\"cutoff\":\"12:00\"}]}")
        .body("cutoffs.day", contains(5));
    put(CALENDAR + "/blackouts/" + TUESDAY + of, "{\"label\":\"Fiesta\"}")
        .body("blackouts.label", contains("Fiesta"));
    put(CALENDAR + "/blackouts/" + WEDNESDAY + of, "{\"label\":\"\"}")
        .body("blackouts.date", contains(TUESDAY, WEDNESDAY));
    get(CALENDAR + of).body("cutoffs.day", contains(5)).body("blackouts.date.size()", is(2));
    get(CALENDAR).body("cutoffs", empty()).body("blackouts", empty());
    get(CALENDAR + at(s.main())).body("cutoffs", empty()).body("blackouts", empty());
    String wednesday = "/api/" + CALENDAR + "/blackouts/" + WEDNESDAY;
    given().basePath("").delete(wednesday).then().statusCode(404);
    given().basePath("").delete(wednesday + of).then().statusCode(204);
    put(CALENDAR + "/blackouts/" + THURSDAY, "{\"label\":\"\"}");
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("2026-11-17", "5=12:00:00"), BranchFixtures.rowsOf(c, s.cebu()));
      assertEquals(List.of(THURSDAY), BranchFixtures.rowsOf(c, s.main()));
    }
  }

  // B-CAL1: an order due on the closed date at each branch
  @Test
  @TestSecurity(
      user = "branch-calendar-orders",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-calendar-orders")})
  void eachBranchCountsItsOwnOrdersOnADayItCloses() throws SQLException {
    clock.pin(manila("2026-11-16T10:00:00"));
    StockShop s;
    long cebu;
    try (Connection c = source.getConnection()) {
      s = StockShop.make(c, "branch-calendar-orders");
      cebu = BranchFixtures.cebu(c, s.tenant());
      BranchFixtures.move(c, s.rosa(), cebu);
      for (long reseller : new long[] {s.rosa(), s.rosa(), s.ben()})
        TestSql.execute(
            c,
            "UPDATE sales_order SET delivery_date = ?::date WHERE id = ?",
            TUESDAY,
            s.order(c, reseller, 1, "placed", StockShop.line(s.smallPack(), "1")));
    }
    String day = CALENDAR + "/blackouts/" + TUESDAY;
    put(day, "{\"label\":\"\"}").body("blackouts.openOrders", contains(1));
    put(day + at(cebu), "{\"label\":\"\"}").body("blackouts.openOrders", contains(2));
  }

  // B-CAL1
  @Test
  @TestSecurity(
      user = "branch-settings",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-settings")})
  void theSettingsAndTheirPreviewAreOfTheNamedBranch() throws SQLException {
    clock.pin(manila("2026-11-16T10:00:00"));
    var s = two("branch-settings");
    String business;
    try (Connection c = source.getConnection()) {
      BranchFixtures.closeDay(c, s.cebu(), TUESDAY);
      business = BranchFixtures.calendarOf(c, "business", s.shop().tenant());
    }
    get("settings" + at(s.cebu())).body("cutoff", is("14:00:00")).body("deliveryDays", contains(6, 7));
    get("settings").body("cutoff", is("16:00:00"));
    put(
            "settings" + at(s.cebu()),
            "{\"name\":\"Santos\",\"cutoff\":\"13:00\",\"deliveryDays\":[2,3]}")
        .body("name", is("Santos"))
        .body("cutoff", is("13:00:00"))
        .body("deliveryDays", contains(2, 3));
    get("settings").body("name", is("Santos")).body("cutoff", is("16:00:00"));
    String preview = "settings/preview?cutoff=16:00&deliveryDays=2&deliveryDays=3";
    get(preview).body("deliveryDate", is(TUESDAY));
    get(preview + "&branchId=" + s.cebu()).body("deliveryDate", is(WEDNESDAY));
    try (Connection c = source.getConnection()) {
      assertEquals("13:00:00 {2,3}", BranchFixtures.calendarOf(c, "branch", s.cebu()));
      assertEquals(business, BranchFixtures.calendarOf(c, "business", s.shop().tenant()));
    }
  }

  // B-I2: who has no business has no branch to name.
  @Test
  @TestSecurity(
      user = "branch-preview-nobody",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-preview-nobody")})
  void aBranchIsNotPreviewedByACallerWithoutABusiness() throws SQLException {
    var s = two("branch-preview-somebody");
    given()
        .basePath("")
        .get("/api/settings/preview?cutoff=16:00&deliveryDays=2&branchId=" + s.main())
        .then()
        .statusCode(404)
        .body("detail", is("Not found"));
  }

  // B-CAL2
  @Test
  @TestSecurity(
      user = "branch-dates",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-dates")})
  void theCutoffsAndDaysOffOfABranchDateItsResellersOnly() throws SQLException {
    clock.pin(manila("2026-11-16T15:00:00"));
    var s = two("branch-dates");
    BranchApi.edit(s.main(), BranchApi.edited("Main", "14:00", "[1,2,3,4,5]"))
        .then()
        .statusCode(200);
    BranchApi.edit(s.cebu(), BranchApi.edited("Cebu", "16:00", "[1,2,3,4,5]"))
        .then()
        .statusCode(200);
    assertEquals(WEDNESDAY, promised(s.shop().benToken()));
    assertEquals(TUESDAY, promised(s.shop().rosaToken()));
    put(CALENDAR + "/blackouts/" + TUESDAY + at(s.cebu()), "{\"label\":\"\"}");
    put(CALENDAR + "/blackouts/" + WEDNESDAY + at(s.cebu()), "{\"label\":\"\"}");
    assertEquals(WEDNESDAY, promised(s.shop().benToken()));
    assertEquals(THURSDAY, promised(s.shop().rosaToken()));
  }

  private static String promised(String token) {
    return given().basePath("").get("/api/order/" + token).path("deliveryDate");
  }
}
