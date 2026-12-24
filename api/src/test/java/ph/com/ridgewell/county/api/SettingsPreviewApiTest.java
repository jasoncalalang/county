package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import ph.com.ridgewell.county.TestClock;

/** Settings and set-up forms preview the delivery date for unsaved values. */
@QuarkusTest
class SettingsPreviewApiTest {
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  @ParameterizedTest(name = "{0} Manila gives {1}")
  @CsvSource({
    "2026-11-16T15:59:59.999999, 2026-11-17",
    "2026-11-16T16:00:00,        2026-11-23",
    "2026-11-16T16:00:00.000001, 2026-11-23"
  })
  @TestSecurity(
      user = "preview-no-business",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "preview-no-business")})
  void previewsDeliveryDateForUnsavedValuesWithoutABusiness(String local, String expected) {
    clock.pin(manila(local));

    given()
        .basePath("")
        .queryParam("cutoff", "16:00")
        .queryParam("deliveryDays", 1, 2)
        .get("/api/settings/preview")
        .then()
        .statusCode(200)
        .body("timeZone", is("Asia/Manila"))
        .body("deliveryDate", is(expected));
  }

  @Test
  @TestSecurity(
      user = "preview-invalid",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "preview-invalid")})
  void invalidValuesAreFieldErrors() {
    given()
        .basePath("")
        .queryParam("cutoff", "25:00")
        .queryParam("deliveryDays", 1)
        .get("/api/settings/preview")
        .then()
        .statusCode(422)
        .contentType("application/problem+json")
        .body("errors", hasKey("cutoff"));
    given()
        .basePath("")
        .queryParam("cutoff", "16:00")
        .get("/api/settings/preview")
        .then()
        .statusCode(422)
        .body("errors", hasKey("deliveryDays"));
    for (String day : new String[] {"0", "8", "monday"})
      given()
          .basePath("")
          .queryParam("cutoff", "16:00")
          .queryParam("deliveryDays", day)
          .get("/api/settings/preview")
          .then()
          .statusCode(422)
          .body("errors", hasKey("deliveryDays"));
  }

  @Inject AgroalDataSource source;

  private static ValidatableResponse preview() {
    return given()
        .basePath("")
        .queryParam("cutoff", "16:00")
        .queryParam("deliveryDays", 1, 2, 3, 4, 5, 6, 7)
        .get("/api/settings/preview")
        .then()
        .statusCode(200);
  }

  /** Tue 17 Nov is a day without delivery and Friday's cut-off is 12:00. */
  private void calendarOf(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      CalendarFixtures.closeDay(c, tenant, "2026-11-17", "");
      CalendarFixtures.cutoff(c, tenant, 5, "12:00");
    }
  }

  /** What the preview gives a caller whose business has {@link #calendarOf}'s calendar. */
  private void previewsWithTheCalendar() {
    clock.pin(manila("2026-11-16T10:00:00"));
    preview().body("deliveryDate", is("2026-11-18")).body("cutoff", is("16:00:00"));
    clock.pin(manila("2026-11-20T12:30:00"));
    preview().body("deliveryDate", is("2026-11-22")).body("cutoff", is("12:00:00"));
  }

  // S1
  @Test
  @TestSecurity(
      user = "preview-calendar-owner",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "preview-calendar-owner")})
  void theOwnersPreviewAppliesTheBusinessesCalendarToTheUnsavedValues() throws SQLException {
    try (Connection c = source.getConnection()) {
      calendarOf(TestOwners.createBusiness(c, "preview-calendar-owner"));
    }
    previewsWithTheCalendar();
  }

  // S1
  @Test
  @TestSecurity(
      user = "preview-calendar-staff",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "preview-calendar-staff")})
  void aStaffMembersPreviewAppliesTheSameCalendar() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "preview-calendar-staff-owner");
      TestOwners.addStaff(c, tenant, "preview-calendar-staff");
      calendarOf(tenant);
    }
    previewsWithTheCalendar();
  }

  // S1
  @Test
  @TestSecurity(
      user = "preview-calendar-nobody",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "preview-calendar-nobody")})
  void aCallerWithNoBusinessGetsThePlainRuleAndTheCutoffTheySent() throws SQLException {
    try (Connection c = source.getConnection()) {
      calendarOf(TestOwners.createBusiness(c, "preview-calendar-somebody-else"));
    }
    clock.pin(manila("2026-11-16T10:00:00"));
    preview().body("deliveryDate", is("2026-11-17")).body("cutoff", is("16:00:00"));
    clock.pin(manila("2026-11-20T12:30:00"));
    preview().body("deliveryDate", is("2026-11-21")).body("cutoff", is("16:00:00"));
  }

  @Test
  void previewRequiresSignIn() {
    given()
        .basePath("")
        .queryParam("cutoff", "16:00")
        .queryParam("deliveryDays", 1)
        .get("/api/settings/preview")
        .then()
        .statusCode(401);
  }
}
