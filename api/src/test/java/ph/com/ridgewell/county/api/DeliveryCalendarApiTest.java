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

  static ValidatableResponse calendar() {
    return given().basePath("").get(CALENDAR).then().statusCode(200);
  }

  static Response saveCutoffs(String body) {
    return ClockFixtures.json().body(body).put(CUTOFFS);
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
}
