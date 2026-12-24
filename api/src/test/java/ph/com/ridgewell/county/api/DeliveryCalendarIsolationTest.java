package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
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
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.api.DiscrepancyFixtures.Shop;

/**
 * The delivery calendar across tenants and callers (plan PI7, I1 to I3): the tenant comes from the
 * caller's membership, days and cut-offs are keyed by date and weekday, and a reseller of another
 * business is not found.
 */
@QuarkusTest
class DeliveryCalendarIsolationTest {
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

  /** Business A, with a Saturday cut-off of 10:00 and Christmas without delivery. */
  private Shop businessA() throws SQLException {
    try (Connection c = source.getConnection()) {
      var a = DiscrepancyFixtures.shop(c, "calendar-iso-a-" + UUID.randomUUID());
      CalendarFixtures.cutoff(c, a.tenant(), 6, "10:00");
      CalendarFixtures.closeDay(c, a.tenant(), "2026-12-25", "A's note");
      return a;
    }
  }

  private List<String> cutoffsOf(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.rows(
              c,
              "SELECT day_of_week || '=' || cutoff AS r FROM cutoff_override WHERE tenant_id = ?"
                  + " ORDER BY day_of_week",
              tenant)
          .stream()
          .map(r -> (String) r.get("r"))
          .toList();
    }
  }

  // I1
  @Test
  @TestSecurity(
      user = "calendar-iso-b",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-iso-b")})
  void anotherBusinessesCalendarIsNeitherShownNorMovedNorMovesItsDates() throws SQLException {
    var a = businessA();
    shop("calendar-iso-b");

    var view = DeliveryCalendarApiTest.calendar().extract();
    assertEquals(List.of(), view.jsonPath().getList("cutoffs"));
    assertEquals(List.of(), view.jsonPath().getList("blackouts"));

    DeliveryCalendarApiTest.saveCutoffs(DeliveryCalendarApiTest.cutoffs("5=12:00"))
        .then()
        .statusCode(200);
    assertEquals(List.of("6=10:00:00"), cutoffsOf(a.tenant()));
    clock.pin(manila("2026-11-20T12:30:00"));
    assertEquals("2026-11-21", ClockFixtures.place(a).getString("deliveryDate"));
  }

  private List<String> daysOf(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.rows(
              c,
              "SELECT blackout_date || ' ' || label AS r FROM delivery_blackout WHERE tenant_id = ?"
                  + " ORDER BY blackout_date",
              tenant)
          .stream()
          .map(r -> (String) r.get("r"))
          .toList();
    }
  }

  // I1
  @Test
  @TestSecurity(
      user = "calendar-iso-b-days",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-iso-b-days")})
  void anotherBusinessesDaysAreNeitherShownNorChangedNorCounted() throws SQLException {
    var a = businessA();
    var b = shop("calendar-iso-b-days");
    try (Connection c = source.getConnection()) {
      long order =
          DiscrepancyFixtures.order(c, a, a.rosa(), "placed", DiscrepancyFixtures.ham(a, "1")).id();
      TestSql.execute(c, "UPDATE sales_order SET delivery_date = '2026-12-25' WHERE id = ?", order);
    }
    clock.pin(manila("2026-11-16T10:00:00"));

    DeliveryCalendarApiTest.closeDay("2026-12-25", "B's note")
        .then()
        .statusCode(200)
        .body("blackouts.label", contains("B's note"))
        .body("blackouts.openOrders", contains(0));
    DeliveryCalendarApiTest.openDay("2026-12-24").then().statusCode(404);
    try (Connection c = source.getConnection()) {
      CalendarFixtures.closeDay(c, a.tenant(), "2026-12-24", "A only");
    }
    DeliveryCalendarApiTest.openDay("2026-12-24").then().statusCode(404).body("detail", is("Not found"));
    DeliveryCalendarApiTest.calendar().body("blackouts.date", contains("2026-12-25"));

    assertEquals(List.of("2026-12-24 A only", "2026-12-25 A's note"), daysOf(a.tenant()));
    assertEquals(List.of("2026-12-25 B's note"), daysOf(b.tenant()));
    DeliveryCalendarApiTest.closeDay("2026-11-17", "").then().statusCode(200);
    assertEquals("2026-11-17", ClockFixtures.catalog(a).getString("deliveryDate"));
  }

  /** Business A's Rosa, set by the test before it walks {@link #CALLS}. */
  private static volatile long resellerOfA;

  private static final List<Function<String, Response>> CALLS =
      List.of(
          bearer -> request(bearer).get(DeliveryCalendarApiTest.CALENDAR),
          bearer ->
              request(bearer)
                  .body(DeliveryCalendarApiTest.cutoffs("5=12:00"))
                  .put(DeliveryCalendarApiTest.CUTOFFS),
          bearer -> request(bearer).body("{}").put(DeliveryCalendarApiTest.BLACKOUTS + "2026-12-31"),
          bearer -> request(bearer).delete(DeliveryCalendarApiTest.BLACKOUTS + "2026-12-25"),
          bearer ->
              request(bearer)
                  .body("{\"deliveryDays\":[2]}")
                  .put("/api/resellers/" + resellerOfA + "/delivery-days"));

  private static io.restassured.specification.RequestSpecification request(String bearer) {
    var request = given().basePath("").contentType("application/json");
    return bearer == null ? request : request.header("Authorization", "Bearer " + bearer);
  }

  // I3
  @Test
  void noCredentialAndAResellersLinkTokenAsTheBearerAreUnauthorized() throws SQLException {
    var a = businessA();
    resellerOfA = a.rosa();
    for (var call : CALLS) {
      call.apply(null).then().statusCode(401);
      call.apply(a.rosaToken()).then().statusCode(401);
    }
    assertEquals(List.of("6=10:00:00"), cutoffsOf(a.tenant()));
    assertEquals(List.of("2026-12-25 A's note"), daysOf(a.tenant()));
    assertEquals("{}", resellerDaysOf(a.rosa()));
  }

  // I3
  @Test
  @TestSecurity(
      user = "calendar-iso-nobody",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-iso-nobody")})
  void aSignedInUserWithNoBusinessIsNotFound() throws SQLException {
    var a = businessA();
    resellerOfA = a.rosa();
    for (var call : CALLS) call.apply(null).then().statusCode(404).body("detail", is("Not found"));
    assertEquals(List.of("2026-12-25 A's note"), daysOf(a.tenant()));
    assertEquals("{}", resellerDaysOf(a.rosa()));
  }

  // I3
  @Test
  @TestSecurity(
      user = "calendar-iso-claims",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-iso-claims")})
  void aTenantOrRoleNamedInTheRequestChangesNothing() throws SQLException {
    var other = businessA();
    var own = shop("calendar-iso-claims");
    String claims = ",\"tenantId\":" + other.tenant() + ",\"role\":\"owner\"}";
    String body = DeliveryCalendarApiTest.cutoffs("5=12:00");
    given()
        .basePath("")
        .contentType("application/json")
        .queryParam("tenantId", other.tenant())
        .queryParam("role", "owner")
        .body(body.substring(0, body.length() - 1) + claims)
        .put(DeliveryCalendarApiTest.CUTOFFS)
        .then()
        .statusCode(200)
        .body("cutoffs.day", contains(5));
    given()
        .basePath("")
        .queryParam("tenantId", other.tenant())
        .get(DeliveryCalendarApiTest.CALENDAR)
        .then()
        .statusCode(200)
        .body("cutoffs.day", contains(5))
        .body("blackouts", empty());
    clock.pin(manila("2026-11-16T10:00:00"));
    given()
        .basePath("")
        .contentType("application/json")
        .queryParam("tenantId", other.tenant())
        .body("{\"label\":\"Own\"" + claims)
        .put(DeliveryCalendarApiTest.BLACKOUTS + "2026-12-31")
        .then()
        .statusCode(200);
    given()
        .basePath("")
        .queryParam("tenantId", other.tenant())
        .delete(DeliveryCalendarApiTest.BLACKOUTS + "2026-12-25")
        .then()
        .statusCode(404);
    assertEquals(List.of("5=12:00:00"), cutoffsOf(own.tenant()));
    assertEquals(List.of("6=10:00:00"), cutoffsOf(other.tenant()));
    assertEquals(List.of("2026-12-31 Own"), daysOf(own.tenant()));
    assertEquals(List.of("2026-12-25 A's note"), daysOf(other.tenant()));
    given()
        .basePath("")
        .contentType("application/json")
        .queryParam("tenantId", other.tenant())
        .body("{\"deliveryDays\":[2]" + claims)
        .put("/api/resellers/" + own.rosa() + "/delivery-days")
        .then()
        .statusCode(200);
    assertEquals("{2}", resellerDaysOf(own.rosa()));
    assertEquals("{}", resellerDaysOf(other.rosa()));
  }

  private String resellerDaysOf(long reseller) throws SQLException {
    try (Connection c = source.getConnection()) {
      return (String)
          TestSql.one(c, "SELECT delivery_days::text AS d FROM reseller WHERE id = ?", reseller)
              .get("d");
    }
  }

  private long entriesOf(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.entries(c, tenant).size();
    }
  }

  // I2
  @Test
  @TestSecurity(
      user = "calendar-iso-days-a",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-iso-days-a")})
  void anOwnerSetsTheirOwnResellersDays() throws SQLException {
    var a = shop("calendar-iso-days-a");
    ResellerDeliveryDaysApiTest.saveDays(a.rosa(), "[2,5]").then().statusCode(200);
    assertEquals("{2,5}", resellerDaysOf(a.rosa()));
  }

  // I2
  @Test
  @TestSecurity(
      user = "calendar-iso-days-b",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-iso-days-b")})
  void anotherBusinessesResellerIsNotFoundAndNothingIsWrittenOrRecorded() throws SQLException {
    var a = businessA();
    try (Connection c = source.getConnection()) {
      CalendarFixtures.resellerDays(c, a.rosa(), "{2,5}");
    }
    var b = shop("calendar-iso-days-b");
    ResellerDeliveryDaysApiTest.saveDays(b.rosa(), "[3]").then().statusCode(200);
    var refused = ResellerDeliveryDaysApiTest.saveDays(a.rosa(), "[3]");
    refused.then().statusCode(404).body("detail", is("Not found"));
    assertEquals(
        ResellerDeliveryDaysApiTest.saveDays(999_999_999L, "[3]").asString(), refused.asString());
    assertEquals("{2,5}", resellerDaysOf(a.rosa()));
    assertEquals(0, entriesOf(a.tenant()));
    assertEquals(1, entriesOf(b.tenant()));
  }
}
