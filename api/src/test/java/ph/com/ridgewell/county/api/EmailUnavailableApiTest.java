package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.NotificationApi.email;
import static ph.com.ridgewell.county.api.NotificationApi.settings;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.domain.NotificationRules;
import ph.com.ridgewell.county.persistence.EmailRound;

/** A deployment that was given no mail server (plan PI19, B-U1, T23 and T26). */
@QuarkusTest
@TestProfile(EmailUnavailableApiTest.NoMail.class)
class EmailUnavailableApiTest {
  /** The variable set to nothing, which is how a deployment without it reads. */
  public static class NoMail implements QuarkusTestProfile {
    @Override
    public Map<String, String> getConfigOverrides() {
      return Map.of("county.mail.from", "");
    }
  }

  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;
  @Inject EmailRound round;

  @BeforeEach
  void onTheShopsDay() throws SQLException {
    EmailFixtures.nothingLeft(source);
    clock.pin(AT);
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  @Test
  @TestSecurity(
      user = "email-unavailable",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "email-unavailable")})
  void nobodyCanTurnEmailOnAndTheRestWorks() throws SQLException {
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, "email-unavailable");
      NotificationFixtures.placements(c, s, 1, AT);
    }
    settings().then().statusCode(200).body("email", is(false)).body("emailAvailable", is(false));
    email(true)
        .then()
        .statusCode(503)
        .contentType("application/problem+json")
        .body("detail", is("Email is not set up on this server"));
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of(),
          TestSql.rows(c, "SELECT * FROM notification_setting WHERE tenant_id = ?", s.tenant()));
    }
    email(false).then().statusCode(200).body("email", is(false)).body("emailAvailable", is(false));
    NotificationApi.list("").then().statusCode(200).body("items", hasSize(1));
  }

  // The settings were taken away after a member turned it on.
  @Test
  @TestSecurity(
      user = "email-taken-away",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "email-taken-away")})
  void aSwitchThatWasOnStaysOnAndCanBeTurnedOff() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = PaymentShop.make(c, "email-taken-away");
      NotificationFixtures.wantsEmail(c, s.tenant(), s.owner(c), AT);
    }
    settings().then().statusCode(200).body("email", is(true)).body("emailAvailable", is(false));
    email(false).then().statusCode(200).body("email", is(false)).body("emailAvailable", is(false));
  }

  // T26: what happened meanwhile is not mailed once there is a server; and a round has an end.
  @Test
  void whatHappensIsSeenToSoManyARoundAndNothingIsToBeSent() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = PaymentShop.make(c, "email-unavailable-" + UUID.randomUUID());
      NotificationFixtures.wantsEmail(c, s.tenant(), s.owner(c), AT);
      var ids = NotificationFixtures.placements(c, s, NotificationRules.EVENTS_A_ROUND + 1, AT);
      var before = NotificationFixtures.rows(c, s.tenant());

      assertEquals(0, round.run());

      assertEquals(1, EmailFixtures.waiting(c, s.tenant()));
      var after = NotificationFixtures.rows(c, s.tenant());
      assertEquals(null, after.getLast().get("dispatched_at"));
      assertEquals(ids.getFirst(), after.getFirst().get("id"));
      assertEquals(Timestamp.from(AT), after.getFirst().get("dispatched_at"));
      for (var row : after) row.put("dispatched_at", null);
      assertEquals(before, after);
      assertEquals(0, round.run());
      assertEquals(0, EmailFixtures.waiting(c, s.tenant()));
      assertEquals(List.of(), EmailFixtures.deliveries(c, s.tenant()));
    }
  }
}
