package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.path.json.JsonPath;
import jakarta.inject.Inject;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** The application records the time its clock gives, and a test can pin that clock. */
@QuarkusTest
class ClockApiTest {
  private static final String JSON = "application/json";

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private DiscrepancyFixtures.Shop shop(String subject) throws SQLException {
    try (var c = source.getConnection()) {
      return DiscrepancyFixtures.shop(c, subject);
    }
  }

  private static JsonPath owner(long order, String action, String body) {
    var request = given().basePath("");
    if (body != null) request = request.contentType(JSON).body(body);
    return request.post("/api/orders/" + order + "/" + action).then().statusCode(200).extract().jsonPath();
  }

  @Test
  @TestSecurity(
      user = "clock-place",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "clock-place")})
  void anOrderPlacedAtAPinnedInstantRecordsThatInstant() throws SQLException {
    var s = shop("clock-place");
    Instant at = manila("2026-11-16T10:00:00");
    clock.pin(at);

    assertEquals(at.toString(), ClockFixtures.place(s).getString("placedAt"));
  }

  @Test
  @TestSecurity(
      user = "clock-events",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "clock-events")})
  void everyRecordedTimeOfAnOrderIsTheInstantItsActionRanAt() throws SQLException {
    var s = shop("clock-events");
    Instant placed = manila("2026-11-16T10:00:00");
    Instant confirmed = manila("2026-11-16T10:05:00.000001");
    Instant delivered = manila("2026-11-17T09:30:00");
    Instant filed = manila("2026-11-17T09:45:00");
    Instant paid = manila("2026-11-18T08:00:00.123456");

    clock.pin(placed);
    var order = ClockFixtures.place(s);
    long id = order.getLong("id");
    assertEquals(placed.toString(), order.getString("placedAt"));

    clock.pin(confirmed);
    assertEquals(confirmed.toString(), owner(id, "confirm", null).getString("confirmedAt"));

    clock.pin(delivered);
    assertEquals(
        delivered.toString(), owner(id, "deliver", "{\"paid\":false}").getString("deliveredAt"));

    clock.pin(filed);
    given()
        .basePath("")
        .contentType(JSON)
        .body(
            DiscrepancyFixtures.body(
                UUID.randomUUID(), "Two were crushed", DiscrepancyFixtures.line(s.ham(), "8")))
        .post("/api/order/" + s.rosaToken() + "/orders/" + id + "/discrepancy")
        .then()
        .statusCode(201)
        .body("filedAt", org.hamcrest.Matchers.is(filed.toString()));

    clock.pin(paid);
    var done = owner(id, "mark-paid", null);
    assertEquals(paid.toString(), done.getString("paidAt"));
    assertEquals(
        List.of(
            confirmed.toString(), delivered.toString(), paid.toString()),
        done.getList("events.at"));
  }
}
