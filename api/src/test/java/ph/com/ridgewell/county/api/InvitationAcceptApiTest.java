package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.ClaimType;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.persistence.Invitations;
import ph.com.ridgewell.county.persistence.Staff;

/** Joining: the invited person's explicit act, and every way it must not work (ADR 0022). */
@QuarkusTest
class InvitationAcceptApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;
  @Inject Invitations invitations;
  @Inject Staff staff;

  private static final Instant NOW = Instant.parse("2026-12-03T02:00:00Z");
  private static final String ALREADY = "You already belong to a business";

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private long business(String ownerSubject) throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, ownerSubject);
      InvitationFixtures.nameBusiness(c, tenant, "Casa Rosa");
      return tenant;
    }
  }

  private long inviteForAWeek(long tenant, String email) throws SQLException {
    try (Connection c = source.getConnection()) {
      return InvitationFixtures.invite(
          c,
          tenant,
          email,
          NOW.minus(Duration.ofDays(1)).toString(),
          NOW.plus(Duration.ofDays(6)).toString());
    }
  }

  private long inviteUntil(long tenant, String email, Instant expiresAt) throws SQLException {
    try (Connection c = source.getConnection()) {
      return InvitationFixtures.invite(
          c, tenant, email, NOW.minus(Duration.ofDays(7)).toString(), expiresAt.toString());
    }
  }

  private long count(String sql, Object... args) throws SQLException {
    try (Connection c = source.getConnection()) {
      return ((Number) TestSql.one(c, sql, args).get("n")).longValue();
    }
  }

  private long staffRows(long tenant) throws SQLException {
    return count("SELECT count(*) AS n FROM staff_member WHERE tenant_id = ?", tenant);
  }

  private long invitationRows(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return InvitationFixtures.invitations(c, tenant);
    }
  }

  private static Response accept(long id) {
    return given().basePath("").post("/api/invitations/" + id + "/accept");
  }

  private static String notFound(Response response) {
    response
        .then()
        .statusCode(404)
        .contentType("application/problem+json")
        .body("detail", is("Not found"))
        .body("errors.size()", is(0));
    return response.asString();
  }

  /** A verified address Google is authoritative for: a Gmail address, or one with an hd claim. */
  private static Requests.TokenEmail rightful(String email) {
    String address = email.strip().toLowerCase(java.util.Locale.ROOT);
    String hostedDomain =
        address.endsWith("@gmail.com") ? null : address.substring(address.indexOf('@') + 1);
    return new Requests.TokenEmail(email, Boolean.TRUE, hostedDomain);
  }

  /**
   * The caller of the request cannot join: the answer is the plain 404 of an unknown invitation and
   * repeats no address, nothing is written, and then the rightful person, another subject whose
   * token can claim the address, joins the same invitation.
   */
  private void assertRefusedThenTheRightfulOneJoins(String invited, String name)
      throws SQLException {
    clock.pin(NOW);
    long tenant = business(name + "-owner");
    long id = inviteForAWeek(tenant, invited);

    String body = notFound(accept(id));
    assertFalse(body.contains(invited), body);
    assertEquals(0, staffRows(tenant));
    assertEquals(1, invitationRows(tenant));

    invitations.accept(name + "-rightful", rightful(invited), id);
    assertEquals(1, staffRows(tenant));
    assertEquals(0, invitationRows(tenant));
  }

  @Test
  @TestSecurity(
      user = "join-unverified",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "join-unverified"),
        @Claim(key = "email", value = "join.unverified@gmail.com"),
        @Claim(key = "email_verified", value = "false", type = ClaimType.BOOLEAN)
      })
  void anUnverifiedAddressCannotJoin() throws SQLException {
    assertRefusedThenTheRightfulOneJoins("join.unverified@gmail.com", "join-unverified");
  }

  @Test
  @TestSecurity(
      user = "join-no-claim",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "join-no-claim"),
        @Claim(key = "email", value = "join.noclaim@gmail.com")
      })
  void aTokenWithNoEmailVerifiedClaimCannotJoin() throws SQLException {
    assertRefusedThenTheRightfulOneJoins("join.noclaim@gmail.com", "join-no-claim");
  }

  @Test
  @TestSecurity(
      user = "join-text-true",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "join-text-true"),
        @Claim(key = "email", value = "join.text@gmail.com"),
        @Claim(key = "email_verified", value = "true", type = ClaimType.STRING)
      })
  void theTextTrueCannotJoin() throws SQLException {
    assertRefusedThenTheRightfulOneJoins("join.text@gmail.com", "join-text-true");
  }

  @Test
  @TestSecurity(
      user = "join-other-domain",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "join-other-domain"),
        @Claim(key = "email", value = "join.other@acme.example"),
        @Claim(key = "email_verified", value = "true", type = ClaimType.BOOLEAN)
      })
  void aVerifiedAddressGoogleIsNotAuthoritativeForCannotJoin() throws SQLException {
    assertRefusedThenTheRightfulOneJoins("join.other@acme.example", "join-other-domain");
  }

  @Test
  @TestSecurity(
      user = "join-dots",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "join-dots"),
        @Claim(key = "email", value = "joindots@gmail.com"),
        @Claim(key = "email_verified", value = "true", type = ClaimType.BOOLEAN)
      })
  void anAddressThatDiffersOnlyByDotsCannotJoin() throws SQLException {
    assertRefusedThenTheRightfulOneJoins("join.dots@gmail.com", "join-dots");
  }

  @Test
  void aLookAlikeAddressOrAnotherAddressCannotJoinWhoeverSignedItInAndTheRightfulOneCan()
      throws SQLException {
    clock.pin(NOW);
    long tenant = business("join-alike-owner");
    long id = inviteForAWeek(tenant, "join.alike@gmail.com");
    for (String claimed :
        List.of(
            "joinalike@gmail.com",
            "join.alike+shop@gmail.com",
            "join.alike@gmail.com.evil.test",
            "join.alike@notgmail.com",
            "join.alik@gmail.com",
            "join.alikе@gmail.com")) {
      for (String hd : new String[] {null, "evil.test"}) {
        var refusal =
            assertThrows(
                Refusal.class,
                () ->
                    invitations.accept(
                        "join-alike-claimant", new Requests.TokenEmail(claimed, Boolean.TRUE, hd), id),
                claimed + " hd=" + hd);
        assertEquals(Refusal.Kind.NOT_FOUND, refusal.kind());
      }
    }
    assertEquals(0, staffRows(tenant));
    assertEquals(1, invitationRows(tenant));
    invitations.accept("join-alike-rightful", rightful("  JOIN.Alike@Gmail.COM "), id);
    assertEquals(1, staffRows(tenant));
  }

  @Test
  @TestSecurity(
      user = "join-ok",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "join-ok"),
        @Claim(key = "name", value = "Ramon Cruz"),
        @Claim(key = "email", value = "Join.Ok@Gmail.com"),
        @Claim(key = "email_verified", value = "true", type = ClaimType.BOOLEAN)
      })
  void acceptingJoinsTheInvitingBusinessAsStaffAndTheOwnerSeesWhoJoined() throws SQLException {
    clock.pin(NOW);
    long tenant = business("join-ok-owner");
    long id = inviteForAWeek(tenant, "join.ok@gmail.com");
    given().basePath("").get("/api/me").then().statusCode(200).body("tenant", nullValue());

    var joined = accept(id);
    joined.then().statusCode(204);
    assertEquals("", joined.asString());

    given()
        .basePath("")
        .get("/api/me")
        .then()
        .statusCode(200)
        .body("tenant.id", is((int) tenant))
        .body("role", is("staff"));
    given().basePath("").get("/api/orders").then().statusCode(200);
    given().basePath("").get("/api/invitations").then().statusCode(200).body("$", hasSize(0));
    assertEquals(0, invitationRows(tenant));

    var roster = staff.list("join-ok-owner");
    assertEquals(0, roster.invitations().size());
    assertEquals(1, roster.staff().size());
    var member = roster.staff().getFirst();
    assertEquals("Ramon Cruz", member.displayName());
    assertEquals("Join.Ok@Gmail.com", member.email());
    assertEquals(NOW, member.joinedAt());
    try (Connection c = source.getConnection()) {
      var row =
          TestSql.one(
              c,
              "SELECT s.user_id, s.invited_by_user_id, b.owner_user_id FROM staff_member s"
                  + " JOIN business b ON b.id = s.tenant_id WHERE s.tenant_id = ?",
              tenant);
      assertEquals(
          ((Number) row.get("owner_user_id")).longValue(),
          ((Number) row.get("invited_by_user_id")).longValue());
      assertNotEquals(row.get("owner_user_id"), row.get("user_id"));
    }
  }

  @Test
  @TestSecurity(
      user = "join-gone",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "join-gone"),
        @Claim(key = "email", value = "join.gone@gmail.com"),
        @Claim(key = "email_verified", value = "true", type = ClaimType.BOOLEAN)
      })
  void anExpiredCancelledUnknownOrAnotherPersonsInvitationIsTheSame404AndOneAMicrosecondBeforeExpiryJoins()
      throws SQLException {
    clock.pin(NOW);
    long tenant = business("join-gone-owner");
    long expired = inviteUntil(tenant, "join.gone@gmail.com", NOW);
    long cancelledTenant = business("join-gone-cancelled-owner");
    long cancelled = inviteForAWeek(cancelledTenant, "join.gone@gmail.com");
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "DELETE FROM staff_invitation WHERE id = ?", cancelled);
    }
    long someoneElses = inviteForAWeek(business("join-gone-else-owner"), "join.someone.else@gmail.com");

    String reference = notFound(accept(Long.MAX_VALUE));
    assertEquals(reference, notFound(accept(expired)));
    assertEquals(reference, notFound(accept(cancelled)));
    assertEquals(reference, notFound(accept(someoneElses)));
    assertEquals(0, staffRows(tenant) + staffRows(cancelledTenant));
    assertEquals(1, invitationRows(tenant));

    long lastMoment = inviteUntil(business("join-gone-edge-owner"), "join.gone@gmail.com", NOW.plus(1, ChronoUnit.MICROS));
    accept(lastMoment).then().statusCode(204);
  }

  @Test
  @TestSecurity(
      user = "join-owner",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "join-owner"),
        @Claim(key = "email", value = "join.owner@gmail.com"),
        @Claim(key = "email_verified", value = "true", type = ClaimType.BOOLEAN)
      })
  void anOwnerCannotJoinAnotherBusinessAndNothingChanges() throws SQLException {
    clock.pin(NOW);
    long own = business("join-owner");
    long other = business("join-owner-other");
    long id = inviteForAWeek(other, "join.owner@gmail.com");

    for (long target : new long[] {id, Long.MAX_VALUE})
      accept(target)
          .then()
          .statusCode(409)
          .contentType("application/problem+json")
          .body("detail", is(ALREADY));
    assertEquals(1, invitationRows(other));
    assertEquals(0, staffRows(other));
    assertEquals(0, staffRows(own));
    given().basePath("").get("/api/me").then().body("tenant.id", is((int) own)).body("role", is("owner"));
  }

  @Test
  @TestSecurity(
      user = "join-staff",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "join-staff"),
        @Claim(key = "email", value = "join.staff@gmail.com"),
        @Claim(key = "email_verified", value = "true", type = ClaimType.BOOLEAN)
      })
  void aStaffMemberCannotJoinAnotherBusinessAndNothingChanges() throws SQLException {
    clock.pin(NOW);
    long home = business("join-staff-home-owner");
    long other = business("join-staff-other-owner");
    try (Connection c = source.getConnection()) {
      TestOwners.addStaff(c, home, "join-staff");
    }
    long id = inviteForAWeek(other, "join.staff@gmail.com");

    accept(id).then().statusCode(409).body("detail", is(ALREADY));
    assertEquals(1, invitationRows(other));
    assertEquals(1, staffRows(home));
    assertEquals(0, staffRows(other));
    given().basePath("").get("/api/me").then().body("tenant.id", is((int) home)).body("role", is("staff"));
  }

  @Test
  @TestSecurity(
      user = "join-after",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "join-after"),
        @Claim(key = "email", value = "somebody.else@gmail.com"),
        @Claim(key = "email_verified", value = "false", type = ClaimType.BOOLEAN)
      })
  void aMemberStaysStaffWhateverTheirTokenSaysOfTheEmailAfterwards() throws SQLException {
    clock.pin(NOW);
    long tenant = business("join-after-owner");
    long id = inviteForAWeek(tenant, "join.after@gmail.com");
    invitations.accept("join-after", rightful("join.after@gmail.com"), id);

    given().basePath("").get("/api/me").then().body("tenant.id", is((int) tenant)).body("role", is("staff"));
    given().basePath("").get("/api/orders").then().statusCode(200);
  }

  @Test
  @TestSecurity(
      user = "join-namesake",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "join-namesake"),
        @Claim(key = "email", value = "join.member@gmail.com"),
        @Claim(key = "email_verified", value = "true", type = ClaimType.BOOLEAN)
      })
  void anotherSubjectWithTheMembersAddressHasNoBusinessAndNothingToClaim() throws SQLException {
    clock.pin(NOW);
    long tenant = business("join-namesake-owner");
    long id = inviteForAWeek(tenant, "join.member@gmail.com");
    invitations.accept("join-namesake-member", rightful("join.member@gmail.com"), id);
    assertEquals(1, staffRows(tenant));

    given().basePath("").get("/api/me").then().body("tenant", nullValue()).body("role", nullValue());
    given().basePath("").get("/api/invitations").then().statusCode(200).body("$", hasSize(0));
    given().basePath("").get("/api/orders").then().statusCode(404);
    notFound(accept(id));
    assertEquals(1, staffRows(tenant));
  }

  @Test
  @TestSecurity(
      user = "join-unseen",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "join-unseen"),
        @Claim(key = "name", value = "Marisol Reyes"),
        @Claim(key = "email", value = "Marisol.Reyes@Gmail.com"),
        @Claim(key = "email_verified", value = "true", type = ClaimType.BOOLEAN)
      })
  void aPersonCountyHasNeverSeenWhoJoinsWithoutAskingForMeIsNamedInTheOwnersList()
      throws SQLException {
    clock.pin(NOW);
    long tenant = business("join-unseen-owner");
    long id = inviteForAWeek(tenant, "marisol.reyes@gmail.com");
    assertEquals(
        0,
        count(
            "SELECT count(*) AS n FROM external_identity WHERE subject = ?", "join-unseen"));

    accept(id).then().statusCode(204);

    var roster = staff.list("join-unseen-owner");
    assertEquals(1, roster.staff().size());
    var member = roster.staff().getFirst();
    assertEquals("Marisol Reyes", member.displayName());
    assertEquals("Marisol.Reyes@Gmail.com", member.email());
  }
}
