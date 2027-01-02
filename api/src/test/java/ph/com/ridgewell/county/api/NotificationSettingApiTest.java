package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.NotificationApi.email;
import static ph.com.ridgewell.county.api.NotificationApi.settings;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** A member's own switch for email (plan PI19, B-P1 and B-V1). */
@QuarkusTest
class NotificationSettingApiTest {
  private static final Instant AT = TestClock.manila("2027-01-05T10:00:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private List<Map<String, Object>> stored(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.rows(
          c,
          "SELECT user_id, email, changed_at FROM notification_setting WHERE tenant_id = ?"
              + " ORDER BY user_id",
          tenant);
    }
  }

  private static void says(Response answer, boolean email) {
    answer
        .then()
        .statusCode(200)
        .header("Cache-Control", "no-store")
        .body("email", is(email))
        .body("emailAvailable", is(true))
        .body("size()", is(2));
  }

  @Test
  @TestSecurity(
      user = "notification-email-owner",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "notification-email-owner")})
  void emailIsOffUntilAMemberTurnsItOnAndCanBeTurnedOffAgain() throws SQLException {
    long tenant;
    long owner;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "notification-email-owner");
      owner = AuditRows.owner(c, tenant);
      TestOwners.addStaff(c, tenant, "notification-email-" + UUID.randomUUID());
    }
    clock.pin(AT);
    says(settings(), false);
    assertEquals(List.of(), stored(tenant));
    for (boolean email : new boolean[] {true, true, false, true}) {
      clock.pin(clock.instant().plusSeconds(60));
      says(email(email), email);
      says(settings(), email);
      assertEquals(
          List.of(
              Map.of(
                  "user_id", owner, "email", email, "changed_at", Timestamp.from(clock.instant()))),
          stored(tenant));
    }
  }

  // T11: whoever asks, it is theirs, and says nothing of another member's.
  @Test
  @TestSecurity(
      user = "notification-email-staff",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "notification-email-staff")})
  void theSwitchOfOneMemberIsNotAnothers() throws SQLException {
    long tenant;
    long owner;
    long staff;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "notification-email-" + UUID.randomUUID());
      owner = AuditRows.owner(c, tenant);
      staff = TestOwners.addStaff(c, tenant, "notification-email-staff");
      NotificationFixtures.wantsEmail(c, tenant, owner, AT);
    }
    clock.pin(Instant.now());
    says(settings(), false);
    says(email(true), true);
    says(email(false), false);
    assertEquals(
        List.of(
            Map.of("user_id", owner, "email", true, "changed_at", Timestamp.from(AT)),
            Map.of(
                "user_id", staff, "email", false, "changed_at",
                Timestamp.from(clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS)))),
        stored(tenant));
  }

  // B-F2, T9: the switch says what a round does.
  @Test
  @TestSecurity(
      user = "notification-email-again",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "notification-email-again")})
  void whoJoinedAgainReadsThatEmailIsOffUntilTheyTurnItOnAgain() throws SQLException {
    clock.pin(AT);
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "notification-email-" + UUID.randomUUID());
      long staff = TestOwners.addStaff(c, tenant, "notification-email-again");
      NotificationFixtures.wantsEmail(c, tenant, staff, AT.minusSeconds(2));
      EmailFixtures.joined(c, staff, AT.minusSeconds(1));
    }
    says(settings(), false);
    says(email(true), true);
    says(settings(), true);
  }

  // B-V1
  @Test
  @TestSecurity(
      user = "notification-email-input",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "notification-email-input")})
  void theSwitchTakesTrueOrFalseAndNothingElse() throws SQLException {
    long tenant;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "notification-email-input");
    }
    for (String wanted :
        List.of("null", "\"\"", "\"true\"", "\"zzz@example.test\"", "1", "0", "0.5", "[true]", "{}"))
      refused("{\"email\":" + wanted + "}", "email");
    refused("{}", "email");
    refused("", "body");
    for (String body : List.of("[]", "true"))
      NotificationApi.sendSettings(body).then().statusCode(400).body("errors.size()", is(0));
    assertEquals(List.of(), stored(tenant));
  }

  private static void refused(String body, String field) {
    NotificationApi.sendSettings(body)
        .then()
        .statusCode(422)
        .body("errors.size()", is(1))
        .body("errors." + field, notNullValue())
        .body(not(containsString("zzz")));
  }
}
