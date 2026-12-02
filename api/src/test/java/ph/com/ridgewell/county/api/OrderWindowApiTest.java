package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import io.restassured.response.ValidatableResponse;
import org.junit.jupiter.api.Test;

/**
 * The owner's ordering hours and closed days. A start and end time, or neither, on one day; the
 * days are weekdays 1 (Monday) to 7 (Sunday) on which orders are not taken.
 */
@QuarkusTest
class OrderWindowApiTest {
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
}
