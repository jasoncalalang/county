package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static ph.com.ridgewell.county.TestClock.manila;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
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
