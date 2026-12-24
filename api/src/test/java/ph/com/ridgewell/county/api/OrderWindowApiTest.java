package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.CatalogFixtures.baseOf;
import static ph.com.ridgewell.county.api.CatalogFixtures.inUnit;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import io.restassured.response.ValidatableResponse;
import jakarta.inject.Inject;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/**
 * The owner's ordering hours and closed days. A start and end time, or neither, on one day; the
 * days are weekdays 1 (Monday) to 7 (Sunday) on which orders are not taken.
 */
@QuarkusTest
class OrderWindowApiTest {
  /** 2026-12-02 is a Wednesday and 2026-12-06 a Sunday. Hours are 08:00 to 17:00 Manila. */
  private static final String CLOSED = "Ordering is closed";

  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private static final String SETTINGS =
      "{\"name\":\"Nena\",\"cutoff\":\"16:00\",\"deliveryDays\":[1,2,3,4,5,6,7]}";

  private static void business() {
    given()
        .basePath("")
        .contentType("application/json")
        .body(SETTINGS)
        .post("/api/tenants")
        .then()
        .statusCode(201);
  }

  private static Response save(String json) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(json)
        .put("/api/settings/order-window");
  }

  private static String window(String start, String end, String days) {
    return "{\"start\":"
        + (start == null ? "null" : "\"" + start + "\"")
        + ",\"end\":"
        + (end == null ? "null" : "\"" + end + "\"")
        + ",\"restrictedDays\":"
        + days
        + "}";
  }

  private static ValidatableResponse refused(Response response, String field, String message) {
    return response
        .then()
        .statusCode(422)
        .contentType("application/problem+json")
        .body("errors", aMapWithSize(1))
        .body("errors." + field, is(message));
  }

  private static ValidatableResponse settings() {
    return given().basePath("").get("/api/settings").then().statusCode(200);
  }

  @Test
  @TestSecurity(user = "window-defaults", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "window-defaults")})
  void aNewBusinessIsAlwaysOpen() {
    business();
    settings()
        .body("orderWindowStart", nullValue())
        .body("orderWindowEnd", nullValue())
        .body("restrictedDays", empty());
  }

  @Test
  @TestSecurity(user = "window-save", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "window-save")})
  void theWindowIsReplacedAndShownOnSettingsAndMe() {
    business();
    save(window("08:00", "17:30", "[7,1]"))
        .then()
        .statusCode(200)
        .body("name", is("Nena"))
        .body("cutoff", is("16:00:00"))
        .body("deliveryDays", contains(1, 2, 3, 4, 5, 6, 7))
        .body("orderWindowStart", is("08:00:00"))
        .body("orderWindowEnd", is("17:30:00"))
        .body("restrictedDays", contains(1, 7));
    settings()
        .body("orderWindowStart", is("08:00:00"))
        .body("orderWindowEnd", is("17:30:00"))
        .body("restrictedDays", contains(1, 7));
    given()
        .basePath("")
        .get("/api/me")
        .then()
        .statusCode(200)
        .body("tenant.orderWindowStart", is("08:00:00"))
        .body("tenant.orderWindowEnd", is("17:30:00"))
        .body("tenant.restrictedDays", contains(1, 7));

    // A second save replaces all three, it does not merge.
    save(window("09:15", "12:00", "[3]"))
        .then()
        .statusCode(200)
        .body("orderWindowStart", is("09:15:00"))
        .body("orderWindowEnd", is("12:00:00"))
        .body("restrictedDays", contains(3));
  }

  @Test
  @TestSecurity(user = "window-reopen", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "window-reopen")})
  void noTimesAndNoDaysReopenOrderingFully() {
    business();
    save(window("08:00", "17:00", "[6,7]")).then().statusCode(200);
    save(window(null, null, "[]"))
        .then()
        .statusCode(200)
        .body("orderWindowStart", nullValue())
        .body("orderWindowEnd", nullValue())
        .body("restrictedDays", empty());
    settings()
        .body("orderWindowStart", nullValue())
        .body("orderWindowEnd", nullValue())
        .body("restrictedDays", empty());
  }

  @Test
  @TestSecurity(user = "window-days-only", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "window-days-only")})
  void closedDaysCanBeSetWithNoHours() {
    business();
    save(window(null, null, "[6,7]"))
        .then()
        .statusCode(200)
        .body("orderWindowStart", nullValue())
        .body("restrictedDays", contains(6, 7));
  }

  @Test
  @TestSecurity(user = "window-time", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "window-time")})
  void aStartOrEndThatIsNotATimeIsRefusedOnThatField() {
    business();
    for (String bad : new String[] {"8am", "24:00", "", "8"}) {
      refused(save(window(bad, "17:00", "[]")), "start", "Enter a time such as 08:00");
      refused(save(window("08:00", bad, "[]")), "end", "Enter a time such as 08:00");
    }
    settings().body("orderWindowStart", nullValue());
  }

  @Test
  @TestSecurity(user = "window-seconds", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "window-seconds")})
  void aTimeWithSecondsOrFractionsIsRefusedBecauseTheWindowIsInHoursAndMinutes() {
    business();
    for (String bad : new String[] {"08:00:30.5", "08:00:30", "08:00:00", "8:00", "08:0"}) {
      refused(save(window(bad, "17:00", "[]")), "start", "Enter a time such as 08:00");
      refused(save(window("08:00", bad.replace("08", "18"), "[]")), "end", "Enter a time such as 08:00");
    }
    settings().body("orderWindowStart", nullValue());
    save(window("08:00", "17:59", "[]")).then().statusCode(200).body("orderWindowEnd", is("17:59:00"));
  }

  @Test
  @TestSecurity(user = "window-pair", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "window-pair")})
  void oneTimeWithoutTheOtherIsRefusedOnTheMissingField() {
    business();
    refused(
        save(window("08:00", null, "[]")),
        "end",
        "Enter both a start and an end time, or neither");
    refused(
        save(window(null, "17:00", "[]")),
        "start",
        "Enter both a start and an end time, or neither");
    settings().body("orderWindowStart", nullValue()).body("orderWindowEnd", nullValue());
  }

  @Test
  @TestSecurity(user = "window-order", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "window-order")})
  void anEndEqualToOrBeforeTheStartIsRefusedOnTheEnd() {
    business();
    refused(save(window("08:00", "08:00", "[]")), "end", "Use an end time after the start time");
    refused(save(window("17:00", "08:00", "[]")), "end", "Use an end time after the start time");
    refused(save(window("22:00", "04:00", "[]")), "end", "Use an end time after the start time");
    save(window("08:00", "08:01", "[]")).then().statusCode(200);
  }

  @Test
  @TestSecurity(user = "window-days", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "window-days")})
  void closedDaysMustBePresentWithinOneToSevenAndLeaveADayOpen() {
    business();
    save(window("08:00", "17:00", "[2]")).then().statusCode(200);
    // Missing, not a list of days, a day outside 1 to 7, a null day.
    for (String body :
        new String[] {
          "{\"start\":\"09:00\",\"end\":\"10:00\"}",
          "{\"start\":\"09:00\",\"end\":\"10:00\",\"restrictedDays\":null}",
          window("09:00", "10:00", "[0]"),
          window("09:00", "10:00", "[8]"),
          window("09:00", "10:00", "[1,8]"),
          window("09:00", "10:00", "[null]")
        })
      save(body).then().statusCode(422).body("errors", hasKey("restrictedDays"));
    refused(
        save(window("09:00", "10:00", "[1,2,3,4,5,6,7]")),
        "restrictedDays",
        "Leave at least one day open");
    // Nothing was saved by any of them.
    settings()
        .body("orderWindowStart", is("08:00:00"))
        .body("orderWindowEnd", is("17:00:00"))
        .body("restrictedDays", contains(2));
  }

  @Test
  @TestSecurity(user = "window-settings", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "window-settings")})
  void savingSettingsLeavesTheWindowAndIgnoresWindowFieldsInItsBody() {
    business();
    save(window("08:00", "17:00", "[7]")).then().statusCode(200);

    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Nena's\",\"cutoff\":\"15:00\",\"deliveryDays\":[1,2,3]}")
        .put("/api/settings")
        .then()
        .statusCode(200)
        .body("name", is("Nena's"))
        .body("cutoff", is("15:00:00"))
        .body("orderWindowStart", is("08:00:00"))
        .body("orderWindowEnd", is("17:00:00"))
        .body("restrictedDays", contains(7));

    given()
        .basePath("")
        .contentType("application/json")
        .body(
            "{\"name\":\"Nena's\",\"cutoff\":\"15:00\",\"deliveryDays\":[1,2,3],"
                + "\"orderWindowStart\":\"01:00\",\"orderWindowEnd\":\"02:00\","
                + "\"restrictedDays\":[1,2]}")
        .put("/api/settings")
        .then()
        .statusCode(200)
        .body("orderWindowStart", is("08:00:00"))
        .body("orderWindowEnd", is("17:00:00"))
        .body("restrictedDays", contains(7));
    settings()
        .body("orderWindowStart", is("08:00:00"))
        .body("restrictedDays", contains(7));
  }

  record Shop(long product, String token) {}

  /** A product, a reseller and a window of 08:00 to 17:00 with Sundays closed. */
  private static Shop shop() {
    business();
    save(window("08:00", "17:00", "[7]")).then().statusCode(200);
    long product =
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"name\":\"Tocino\"," + inUnit("pack") + ",\"price\":120}")
            .post("/api/products")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    String token =
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"name\":\"Rosa\",\"mobile\":\"09171230401\"}")
            .post("/api/resellers")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getString("token");
    return new Shop(product, token);
  }

  private static String placement(Shop s, String key, String extra) {
    return "{\"lines\":[{"
        + baseOf(s.product())
        + ",\"quantity\":2}],\"idempotencyKey\":\""
        + key
        + "\""
        + extra
        + "}";
  }

  private static Response place(Shop s, String key, String extra) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(placement(s, key, extra))
        .post("/api/order/" + s.token() + "/orders");
  }

  private static Response place(Shop s) {
    return place(s, UUID.randomUUID().toString(), "");
  }

  private static void assertClosed(Response response) {
    response
        .then()
        .statusCode(422)
        .contentType("application/problem+json")
        .body("detail", is(CLOSED))
        .body("errors", anEmptyMap());
  }

  @Test
  @TestSecurity(user = "window-place", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "window-place")})
  void placingOutsideTheHoursOrOnAClosedDayIsRefusedAndCreatesNothing() {
    Shop s = shop();

    clock.pin(manila("2026-12-02T07:59:00"));
    assertClosed(place(s));
    clock.pin(manila("2026-12-02T17:00:00"));
    assertClosed(place(s));
    clock.pin(manila("2026-12-02T23:59:59"));
    assertClosed(place(s));
    clock.pin(manila("2026-12-06T12:00:00"));
    assertClosed(place(s));

    given().basePath("").get("/api/orders").then().statusCode(200).body("items", empty());

    // At the start it is accepted, and no order number was spent by the refusals.
    clock.pin(manila("2026-12-02T08:00:00"));
    place(s).then().statusCode(201).body("number", is(1));
    clock.pin(manila("2026-12-02T16:59:59"));
    place(s).then().statusCode(201).body("number", is(2));
  }

  @Test
  @TestSecurity(user = "window-days-gate", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "window-days-gate")})
  void aClosedDayWithNoHoursRefusesOrdersAllDay() {
    Shop s = shop();
    save(window(null, null, "[3]")).then().statusCode(200);

    for (String time : new String[] {"00:00:00", "12:00:00", "23:59:59"}) {
      clock.pin(manila("2026-12-02T" + time));
      assertClosed(place(s));
    }
    clock.pin(manila("2026-12-03T00:00:00"));
    place(s).then().statusCode(201);
  }

  @Test
  @TestSecurity(user = "window-race", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "window-race")})
  void aWindowThatClosesAfterThePriceListWasReadStillRefusesThePlacement() {
    Shop s = shop();

    clock.pin(manila("2026-12-02T16:59:00"));
    given()
        .basePath("")
        .get("/api/order/" + s.token())
        .then()
        .statusCode(200)
        .body("orderingOpen", is(true));
    clock.pin(manila("2026-12-02T17:00:00"));
    assertClosed(place(s));
  }

  private static ValidatableResponse catalog(Shop s) {
    return given().basePath("").get("/api/order/" + s.token()).then().statusCode(200);
  }

  @Test
  @TestSecurity(user = "window-catalog", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "window-catalog")})
  void thePriceListSaysIfOrderingIsOpenAndWhenItOpensAndCloses() {
    Shop s = shop();

    // Open inside the hours: closes today at 17:00 Manila, which is 09:00 UTC.
    clock.pin(manila("2026-12-02T10:00:00"));
    catalog(s)
        .body("orderingOpen", is(true))
        .body("opensAt", nullValue())
        .body("closesAt", is("2026-12-02T09:00:00Z"))
        .body("products", hasSize(1));

    // Before the start: opens at 08:00 today, which is 00:00 UTC.
    clock.pin(manila("2026-12-02T07:00:00"));
    catalog(s)
        .body("orderingOpen", is(false))
        .body("opensAt", is("2026-12-02T00:00:00Z"))
        .body("closesAt", nullValue())
        .body("products", hasSize(1));

    // At the end: opens tomorrow.
    clock.pin(manila("2026-12-02T17:00:00"));
    catalog(s)
        .body("orderingOpen", is(false))
        .body("opensAt", is("2026-12-03T00:00:00Z"))
        .body("closesAt", nullValue());

    // Saturday evening, with Sunday closed: opens on Monday.
    clock.pin(manila("2026-12-05T18:00:00"));
    catalog(s).body("orderingOpen", is(false)).body("opensAt", is("2026-12-07T00:00:00Z"));

    // On the closed day itself, at any hour.
    clock.pin(manila("2026-12-06T12:00:00"));
    catalog(s)
        .body("orderingOpen", is(false))
        .body("opensAt", is("2026-12-07T00:00:00Z"))
        .body("closesAt", nullValue());
  }

  @Test
  @TestSecurity(user = "window-catalog-open", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "window-catalog-open")})
  void withNoHoursThePriceListIsOpenWithNoClosingTimeUnlessTheDayIsClosed() {
    Shop s = shop();
    save(window(null, null, "[]")).then().statusCode(200);
    clock.pin(manila("2026-12-02T23:59:00"));
    catalog(s)
        .body("orderingOpen", is(true))
        .body("opensAt", nullValue())
        .body("closesAt", nullValue());

    // Wednesday closed with no hours: opens at midnight Manila, Thursday.
    save(window(null, null, "[3]")).then().statusCode(200);
    clock.pin(manila("2026-12-02T12:00:00"));
    catalog(s)
        .body("orderingOpen", is(false))
        .body("opensAt", is("2026-12-02T16:00:00Z"))
        .body("closesAt", nullValue());
  }

  @Test
  @TestSecurity(user = "window-replay", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "window-replay")})
  void aReplayedKeyWhileClosedReturnsTheOriginalOrder() {
    Shop s = shop();
    String key = UUID.randomUUID().toString();

    clock.pin(manila("2026-12-02T10:00:00"));
    long id = place(s, key, "").then().statusCode(201).extract().jsonPath().getLong("id");

    clock.pin(manila("2026-12-02T18:00:00"));
    place(s, key, "").then().statusCode(200).body("id", is((int) id));
    given().basePath("").get("/api/orders").then().body("items.size()", is(1));
  }

  @Test
  @TestSecurity(user = "window-body", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "window-body")})
  void aPlacementCannotClaimTheWindowIsOpenOrNameATime() {
    Shop s = shop();

    clock.pin(manila("2026-12-02T18:00:00"));
    assertClosed(
        place(
            s,
            UUID.randomUUID().toString(),
            ",\"orderingOpen\":true,\"placedAt\":\"2026-12-02T10:00:00Z\","
                + "\"time\":\"10:00\",\"timeZone\":\"UTC\",\"deliveryDate\":\"2026-12-03\""));
  }

  @Test
  @TestSecurity(user = "window-quote", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "window-quote")})
  void whileClosedAnAcceptedQuoteIsPlacedAndAnOrderCanBeCancelled() {
    Shop s = shop();
    long reseller =
        given().basePath("").get("/api/resellers").then().extract().jsonPath().getLong("items[0].id");
    clock.pin(manila("2026-12-02T10:00:00"));
    long order = place(s).then().statusCode(201).extract().jsonPath().getLong("id");
    long quote =
        given()
            .basePath("")
            .contentType("application/json")
            .body(
                "{\"resellerId\":"
                    + reseller
                    + ",\"lines\":[{"
                    + baseOf(s.product())
                    + ",\"quantity\":3}],\"expiresOn\":\"2026-12-20\"}")
            .post("/api/quotes")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    given().basePath("").post("/api/quotes/" + quote + "/send").then().statusCode(200);

    // Sunday is closed (see placingOutsideTheHours...). The owner's own offer is still
    // accepted, and a cancel is never refused.
    clock.pin(manila("2026-12-06T12:00:00"));
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}")
        .post("/api/order/" + s.token() + "/quotes/" + quote + "/accept")
        .then()
        .statusCode(201);
    given()
        .basePath("")
        .post("/api/order/" + s.token() + "/orders/" + order + "/cancel")
        .then()
        .statusCode(200)
        .body("status", is("cancelled"));
  }
}
