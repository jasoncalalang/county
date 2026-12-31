package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static ph.com.ridgewell.county.TestClock.manila;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import io.restassured.response.ValidatableResponse;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.api.DiscrepancyFixtures.Shop;

/**
 * The owner's delivery calendar over HTTP (plan PI7, C1 to C9): reading it, saving the cut-offs by
 * weekday, and the days without delivery. Shops deliver every day with a 16:00 cut-off.
 */
@QuarkusTest
class DeliveryCalendarApiTest {
  static final String CALENDAR = "/api/settings/delivery-calendar";
  static final String CUTOFFS = CALENDAR + "/cutoffs";
  private static final String TIME = "Enter a time such as 16:00";

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private Shop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return DiscrepancyFixtures.shop(c, subject);
    }
  }

  static final String BLACKOUTS = CALENDAR + "/blackouts/";
  private static final String MONDAY = "2026-11-16T10:00:00";

  static ValidatableResponse calendar() {
    return given().basePath("").get(CALENDAR).then().statusCode(200);
  }

  static Response saveCutoffs(String body) {
    return ClockFixtures.json().body(body).put(CUTOFFS);
  }

  /** Closes {@code date} with this note, or with a body of no fields for a null note. */
  static Response closeDay(String date, String label) {
    return ClockFixtures.json()
        .body(label == null ? "{}" : "{\"label\":\"" + label + "\"}")
        .put(BLACKOUTS + date);
  }

  static Response openDay(String date) {
    return given().basePath("").delete(BLACKOUTS + date);
  }

  private long rows(long tenant, String date) throws SQLException {
    try (Connection c = source.getConnection()) {
      return ((Number)
              TestSql.one(
                      c,
                      "SELECT count(*) AS n FROM delivery_blackout WHERE tenant_id = ?"
                          + " AND blackout_date = ?::date",
                      tenant,
                      date)
                  .get("n"))
          .longValue();
    }
  }

  /** A cut-offs body of {@code day=HH:mm} pairs, such as {@code "5=12:00"}. */
  static String cutoffs(String... pairs) {
    StringBuilder body = new StringBuilder("{\"cutoffs\":[");
    for (int i = 0; i < pairs.length; i++) {
      String[] pair = pairs[i].split("=");
      if (i > 0) body.append(',');
      body.append("{\"day\":").append(pair[0]).append(",\"cutoff\":\"").append(pair[1]).append("\"}");
    }
    return body.append("]}").toString();
  }

  // C1
  @Test
  @TestSecurity(
      user = "calendar-new",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-new")})
  void aNewBusinessHasNoCutoffsByWeekdayAndNoDaysWithoutDelivery() throws SQLException {
    shop("calendar-new");
    Map<String, Object> view = calendar().extract().jsonPath().getMap("$");
    assertEquals(Map.of("cutoffs", List.of(), "blackouts", List.of()), view);
  }

  // C2
  @Test
  @TestSecurity(
      user = "calendar-cutoffs",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-cutoffs")})
  void savingCutoffsReplacesThemAllAnswersThemByWeekdayAndDatesTheNextOrder() throws SQLException {
    var s = shop("calendar-cutoffs");
    saveCutoffs(cutoffs("6=11:00", "5=12:00"))
        .then()
        .statusCode(200)
        .body("cutoffs.day", contains(5, 6))
        .body("cutoffs.cutoff", contains("12:00:00", "11:00:00"))
        .body("blackouts", empty());
    calendar().body("cutoffs.day", contains(5, 6));
    given().basePath("").get("/api/settings").then().statusCode(200).body("cutoff", is("16:00:00"));

    clock.pin(manila("2026-11-20T12:30:00"));
    assertEquals("2026-11-22", ClockFixtures.place(s).getString("deliveryDate"));

    saveCutoffs(cutoffs("1=09:00")).then().statusCode(200).body("cutoffs.day", contains(1));
    assertEquals("2026-11-21", ClockFixtures.place(s).getString("deliveryDate"));
    saveCutoffs(cutoffs()).then().statusCode(200).body("cutoffs", empty());
    calendar().body("cutoffs", empty());
  }

  /** A refusal on one key of the errors map, whose text does not repeat what was sent. */
  private static void refusedOn(Response response, String key, String sent) {
    response
        .then()
        .statusCode(422)
        .contentType("application/problem+json")
        .body("errors", hasKey(key))
        .body("errors.size()", is(1));
    if (sent != null) assertFalse(response.asString().contains(sent), key + " repeats " + sent);
  }

  // C3
  @Test
  @TestSecurity(
      user = "calendar-cutoffs-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-cutoffs-refused")})
  void eachRefusedCutoffIsAFieldErrorOnItsKeyAndNothingIsSaved() throws SQLException {
    shop("calendar-cutoffs-refused");
    saveCutoffs(cutoffs("5=12:00")).then().statusCode(200);

    refusedOn(saveCutoffs("{}"), "cutoffs", null);
    refusedOn(
        saveCutoffs(
            cutoffs("1=12:00", "2=12:00", "3=12:00", "4=12:00", "5=12:00", "6=12:00", "7=12:00", "1=13:00")),
        "cutoffs",
        null);
    var twice = saveCutoffs(cutoffs("5=12:00", "5=13:00"));
    refusedOn(twice, "cutoffs", "13:00");
    twice.then().body("errors.cutoffs", is("Give each day one cut-off"));
    refusedOn(saveCutoffs("{\"cutoffs\":[{\"cutoff\":\"12:00\"}]}"), "cutoffs[0].day", null);
    refusedOn(saveCutoffs(cutoffs("0=12:00")), "cutoffs[0].day", null);
    refusedOn(saveCutoffs(cutoffs("2=12:00", "8=12:00")), "cutoffs[1].day", null);
    refusedOn(saveCutoffs("{\"cutoffs\":[{\"day\":5}]}"), "cutoffs[0].cutoff", null);
    for (String time : new String[] {"25:00", "12:00:30", "noon"}) {
      var response = saveCutoffs(cutoffs("5=" + time));
      refusedOn(response, "cutoffs[0].cutoff", time);
      response.then().body("errors.'cutoffs[0].cutoff'", is(TIME));
    }

    calendar().body("cutoffs.day", contains(5)).body("cutoffs.cutoff", contains("12:00:00"));
  }

  private List<String> stored(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.rows(
              c,
              "SELECT day_of_week || '=' || cutoff AS r FROM cutoff_override WHERE tenant_id = ?"
                  + " UNION ALL SELECT blackout_date || ' ' || label FROM delivery_blackout"
                  + " WHERE tenant_id = ? ORDER BY 1",
              tenant,
              tenant)
          .stream()
          .map(r -> (String) r.get("r"))
          .toList();
    }
  }

  // C9: a guard for A15, which passes when written.
  @Test
  @TestSecurity(
      user = "calendar-older-saves",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-older-saves")})
  void theSettingsAndOrderWindowSavesLeaveTheCalendarAsStored() throws SQLException {
    var s = shop("calendar-older-saves");
    try (Connection c = source.getConnection()) {
      CalendarFixtures.cutoff(c, s.tenant(), 5, "12:00");
      CalendarFixtures.closeDay(c, s.tenant(), "2026-12-25", "Christmas Day");
    }
    var before = stored(s.tenant());
    assertEquals(List.of("2026-12-25 Christmas Day", "5=12:00:00"), before);

    ClockFixtures.json()
        .body(
            "{\"name\":\"Renamed\",\"cutoff\":\"15:00\",\"deliveryDays\":[1,2,3,4,5,6],"
                + "\"cutoffs\":[],\"blackouts\":[]}")
        .put("/api/settings")
        .then()
        .statusCode(200);
    ClockFixtures.json()
        .body("{\"start\":\"08:00\",\"end\":\"17:00\",\"restrictedDays\":[7],\"cutoffs\":[],"
            + "\"blackouts\":[]}")
        .put("/api/settings/order-window")
        .then()
        .statusCode(200);

    assertEquals(before, stored(s.tenant()));
  }

  // C4
  @Test
  @TestSecurity(
      user = "calendar-days",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-days")})
  void aDayWithoutDeliveryIsSavedTrimmedRelabelledListedFromTodayAndDatesTheNextOrder()
      throws SQLException {
    var s = shop("calendar-days");
    try (Connection c = source.getConnection()) {
      CalendarFixtures.closeDay(c, s.tenant(), "2026-11-10", "Past");
    }
    clock.pin(manila(MONDAY));

    closeDay("2026-11-18", "  Supplier strike  ")
        .then()
        .statusCode(200)
        .body("blackouts.date", contains("2026-11-18"))
        .body("blackouts.label", contains("Supplier strike"))
        .body("blackouts.openOrders", contains(0));
    closeDay("2026-11-17", null).then().statusCode(200);
    ClockFixtures.json().put(BLACKOUTS + "2026-11-20").then().statusCode(200);
    closeDay("2026-11-18", "Strike")
        .then()
        .statusCode(200)
        .body("blackouts.date", contains("2026-11-17", "2026-11-18", "2026-11-20"))
        .body("blackouts.label", contains("", "Strike", ""));
    assertEquals(1, rows(s.tenant(), "2026-11-18"));
    calendar()
        .body("blackouts.date", contains("2026-11-17", "2026-11-18", "2026-11-20"))
        .body("cutoffs", empty());

    assertEquals("2026-11-19", ClockFixtures.place(s).getString("deliveryDate"));
  }

  // C5
  @Test
  @TestSecurity(
      user = "calendar-days-range",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-days-range")})
  void aDayIsADateFromTodayInManilaToTwoYearsAhead() throws SQLException {
    var s = shop("calendar-days-range");
    clock.pin(manila(MONDAY));
    for (String[] refused :
        new String[][] {
          {"tomorrow", "Enter a date such as 2026-11-05"},
          {"2027-02-30", "Enter a date such as 2026-11-05"},
          {"2026-11-15", "Choose today or a later day"},
          {"2028-11-17", "Choose a day within the next two years"}
        }) {
      var response = closeDay(refused[0], "x");
      refusedOn(response, "date", refused[0]);
      response.then().body("errors.date", is(refused[1]));
    }
    assertEquals(0, rows(s.tenant(), "2026-11-15") + rows(s.tenant(), "2028-11-17"));
    closeDay("2026-11-16", null).then().statusCode(200);
    closeDay("2028-11-16", null).then().statusCode(200);

    clock.pin(manila("2026-11-20T23:59:59.999999"));
    closeDay("2026-11-20", null).then().statusCode(200);
    openDay("2026-11-20").then().statusCode(204);
    clock.pin(manila("2026-11-21T00:00:00"));
    refusedOn(closeDay("2026-11-20", null), "date", null);
  }

  // C6
  @Test
  @TestSecurity(
      user = "calendar-days-label",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-days-label")})
  void aNoteOfMoreThanEightyCharactersOrWithANulIsRefusedAndMarkupIsKeptAsText()
      throws SQLException {
    var s = shop("calendar-days-label");
    clock.pin(manila(MONDAY));
    String long81 = "n".repeat(81);
    refusedOn(closeDay("2026-11-17", long81), "label", long81);
    refusedOn(closeDay("2026-11-17", "Strike\\u0000day"), "label", "Strike");
    assertEquals(0, rows(s.tenant(), "2026-11-17"));
    closeDay("2026-11-17", "n".repeat(80)).then().statusCode(200);

    String markup = "<img src=x onerror=alert(1)>";
    closeDay("2026-11-18", markup)
        .then()
        .statusCode(200)
        .body("blackouts.find { it.date == '2026-11-18' }.label", is(markup));
  }

  // C7
  @Test
  @TestSecurity(
      user = "calendar-days-remove",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-days-remove")})
  void removingADayTakesItAwayOnceAndTheNextOrderIsDatedOnIt() throws SQLException {
    var s = shop("calendar-days-remove");
    clock.pin(manila(MONDAY));
    closeDay("2026-11-17", "Strike").then().statusCode(200);
    assertEquals("2026-11-18", ClockFixtures.place(s).getString("deliveryDate"));

    var removed = openDay("2026-11-17");
    removed.then().statusCode(204);
    assertEquals("", removed.asString());
    calendar().body("blackouts", empty());
    openDay("2026-11-17").then().statusCode(404).body("detail", is("Not found"));
    openDay("2026-11-19").then().statusCode(404).body("detail", is("Not found"));
    refusedOn(openDay("tomorrow"), "date", "tomorrow");
    assertEquals("2026-11-17", ClockFixtures.place(s).getString("deliveryDate"));
  }

  // C7: a day before today is not listed, so it is not found either, and its row stays unrecorded.
  @Test
  @TestSecurity(
      user = "calendar-days-remove-past",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-days-remove-past")})
  void aPastDayIsNotListedAndRemovingItIsNotFound() throws SQLException {
    var s = shop("calendar-days-remove-past");
    try (Connection c = source.getConnection()) {
      CalendarFixtures.closeDay(c, s.tenant(), "2026-11-15", "Past");
    }
    clock.pin(manila(MONDAY));
    calendar().body("blackouts", empty());

    openDay("2026-11-15").then().statusCode(404).body("detail", is("Not found"));
    assertEquals(1, rows(s.tenant(), "2026-11-15"));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), AuditRows.entries(c, s.tenant()));
    }
    closeDay("2026-11-16", null).then().statusCode(200);
    openDay("2026-11-16").then().statusCode(204);
  }

  // C8
  @Test
  @TestSecurity(
      user = "calendar-days-orders",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-days-orders")})
  void closingADayWithOrdersCountsThoseStillDueAndChangesNoneOfThem() throws SQLException {
    var s = shop("calendar-days-orders");
    long placed;
    long confirmed;
    List<Long> all = new java.util.ArrayList<>();
    try (Connection c = source.getConnection()) {
      for (String status : List.of("placed", "confirmed", "delivered", "cancelled"))
        all.add(DiscrepancyFixtures.order(c, s, s.rosa(), status, DiscrepancyFixtures.ham(s, "1")).id());
      var other = DiscrepancyFixtures.shop(c, "calendar-days-orders-other");
      all.add(
          DiscrepancyFixtures.order(c, other, other.rosa(), "placed", DiscrepancyFixtures.ham(other, "1"))
              .id());
      for (long id : all)
        TestSql.execute(c, "UPDATE sales_order SET delivery_date = '2026-11-17' WHERE id = ?", id);
    }
    placed = all.get(0);
    confirmed = all.get(1);
    var before = orders(all);
    clock.pin(manila(MONDAY));

    closeDay("2026-11-17", "Strike")
        .then()
        .statusCode(200)
        .body("blackouts.openOrders", contains(2));
    assertEquals(before, orders(all));

    // A second placed order on the closed day, added after the count so it stays 2: the owner
    // confirms and delivers it, and neither action is gated or moves its date.
    long another;
    try (Connection c = source.getConnection()) {
      another =
          DiscrepancyFixtures.order(c, s, s.rosa(), "placed", DiscrepancyFixtures.ham(s, "1")).id();
      TestSql.execute(c, "UPDATE sales_order SET delivery_date = '2026-11-17' WHERE id = ?", another);
    }
    given()
        .basePath("")
        .post("/api/orders/" + another + "/confirm")
        .then()
        .statusCode(200)
        .body("status", is("confirmed"))
        .body("deliveryDate", is("2026-11-17"));
    ClockFixtures.json()
        .body("{\"paid\":false}")
        .post("/api/orders/" + another + "/deliver")
        .then()
        .statusCode(200)
        .body("deliveryDate", is("2026-11-17"));
    ClockFixtures.json()
        .body("{\"paid\":false}")
        .post("/api/orders/" + confirmed + "/deliver")
        .then()
        .statusCode(200);
    given()
        .basePath("")
        .post("/api/order/" + s.rosaToken() + "/orders/" + placed + "/cancel")
        .then()
        .statusCode(200)
        .body("deliveryDate", is("2026-11-17"));
    calendar().body("blackouts.openOrders", contains(0));
  }

  private List<String> orders(List<Long> ids) throws SQLException {
    List<String> rows = new java.util.ArrayList<>();
    try (Connection c = source.getConnection()) {
      for (long id : ids)
        rows.add(
            (String)
                TestSql.one(
                        c,
                        "SELECT delivery_date || ' ' || status AS r FROM sales_order WHERE id = ?",
                        id)
                    .get("r"));
    }
    return rows;
  }

  // Plan PI15, A-C1. No release adds a second branch yet: this one is written by SQL.
  @Test
  @TestSecurity(
      user = "calendar-two-branches",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-two-branches")})
  void theCalendarIsTheFirstBranchesAndAnotherBranchesRowsAreLeft() throws SQLException {
    var s = shop("calendar-two-branches");
    long cebu;
    try (Connection c = source.getConnection()) {
      cebu = BranchFixtures.cebu(c, s.tenant());
      BranchFixtures.cutoff(c, cebu, 1, "08:00");
      BranchFixtures.closeDay(c, cebu, "2026-11-17");
    }
    clock.pin(manila(MONDAY));

    calendar().body("cutoffs", empty()).body("blackouts", empty());
    assertEquals("2026-11-17", ClockFixtures.place(s).getString("deliveryDate"));
    given()
        .basePath("")
        .get("/api/settings/preview?cutoff=16:00&deliveryDays=2&deliveryDays=3")
        .then()
        .statusCode(200)
        .body("deliveryDate", is("2026-11-17"));

    saveCutoffs(cutoffs("5=12:00")).then().statusCode(200).body("cutoffs.day", contains(5));
    closeDay("2026-12-25", "Christmas Day")
        .then()
        .statusCode(200)
        .body("blackouts.date", contains("2026-12-25"));
    openDay("2026-11-17").then().statusCode(404);
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("2026-12-25", "5=12:00:00"),
          BranchFixtures.rowsOf(c, BranchFixtures.first(c, s.tenant())));
      assertEquals(List.of("1=08:00:00", "2026-11-17"), BranchFixtures.rowsOf(c, cebu));
    }
  }
}
