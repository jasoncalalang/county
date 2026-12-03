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
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.persistence.Invitations;

/** The invited person's side: what a signed-in token can see of the invitations it can claim. */
@QuarkusTest
class InvitationApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;
  @Inject Invitations invitations;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private static final Instant NOW = Instant.parse("2026-12-03T02:00:00Z");

  private long business(String ownerSubject, String name) throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, ownerSubject);
      InvitationFixtures.nameBusiness(c, tenant, name);
      return tenant;
    }
  }

  private long invite(long tenant, String email, Instant invitedAt, Instant expiresAt)
      throws SQLException {
    try (Connection c = source.getConnection()) {
      return InvitationFixtures.invite(c, tenant, email, invitedAt.toString(), expiresAt.toString());
    }
  }

  private long inviteForAWeek(long tenant, String email) throws SQLException {
    return invite(tenant, email, NOW.minus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(6)));
  }

  private static Response list() {
    return given().basePath("").get("/api/invitations");
  }

  /** The token of the rightful claimant, for the check that the invitation was there all along. */
  private static Requests.TokenEmail rightful(String email) {
    return new Requests.TokenEmail(email, Boolean.TRUE, null);
  }

  @Test
  @TestSecurity(
      user = "inv-list",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "inv-list"),
        @Claim(key = "email", value = "Inv.List@Gmail.com"),
        @Claim(key = "email_verified", value = "true", type = ClaimType.BOOLEAN)
      })
  void aVerifiedTokenSeesTheUnexpiredInvitationsForItsAddressWithTheBusinessNameAndNoMore()
      throws SQLException {
    clock.pin(NOW);
    long casaRosa = business("inv-list-a", "Casa Rosa");
    long tindahan = business("inv-list-b", "Tindahan Ben");
    long lapsed = business("inv-list-c", "Lapsed Foods");
    long justIn = business("inv-list-d", "Just In Time");
    long cancelled = business("inv-list-e", "Cancelled Co");
    long first = invite(casaRosa, "inv.list@gmail.com", NOW.minus(Duration.ofDays(2)), NOW.plus(Duration.ofDays(5)));
    long second = invite(tindahan, "inv.list@gmail.com", NOW.minus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(6)));
    // Expired at this very instant: gone. A microsecond later: still there.
    invite(lapsed, "inv.list@gmail.com", NOW.minus(Duration.ofDays(7)), NOW);
    long edge =
        invite(
            justIn,
            "inv.list@gmail.com",
            NOW.minus(Duration.ofDays(7)),
            NOW.plus(1, ChronoUnit.MICROS));
    long gone = invite(cancelled, "inv.list@gmail.com", NOW.minus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(6)));
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "DELETE FROM staff_invitation WHERE id = ?", gone);
    }
    inviteForAWeek(casaRosa, "someone.else@gmail.com");

    var response = list();
    response.then().statusCode(200).contentType("application/json");
    var body = response.jsonPath();
    // Oldest invitation first, whatever order the rows were written in.
    assertEquals(
        List.of((int) edge, (int) first, (int) second), body.getList("id"), response.asString());
    assertEquals(List.of("Just In Time", "Casa Rosa", "Tindahan Ben"), body.getList("businessName"));
    assertEquals(
        List.of(
            NOW.minus(Duration.ofDays(7)).toString(),
            NOW.minus(Duration.ofDays(2)).toString(),
            NOW.minus(Duration.ofDays(1)).toString()),
        body.getList("invitedAt"));
    assertEquals(
        List.of(
            NOW.plus(1, ChronoUnit.MICROS).toString(),
            NOW.plus(Duration.ofDays(5)).toString(),
            NOW.plus(Duration.ofDays(6)).toString()),
        body.getList("expiresAt"));
    Set<String> keys = new TreeSet<>();
    for (Object each : body.getList("$")) keys.addAll(((Map<?, ?>) each).keySet().stream().map(Object::toString).toList());
    assertEquals(Set.of("businessName", "expiresAt", "id", "invitedAt"), keys);
    assertFalse(response.asString().contains("inv.list@gmail.com"), response.asString());
  }

  @Test
  @TestSecurity(
      user = "inv-workspace",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "inv-workspace"),
        @Claim(key = "email", value = "Inv.Workspace@Acme.Example"),
        @Claim(key = "email_verified", value = "true", type = ClaimType.BOOLEAN),
        @Claim(key = "hd", value = "acme.example")
      })
  void aWorkspaceAddressWithAHostedDomainClaimIsSeenToo() throws SQLException {
    clock.pin(NOW);
    long tenant = business("inv-workspace-owner", "Acme Foods");
    long id = inviteForAWeek(tenant, "inv.workspace@acme.example");

    list().then().statusCode(200).body("id", contains((int) id)).body("businessName", contains("Acme Foods"));
  }

  @Test
  @TestSecurity(
      user = "inv-none",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "inv-none")})
  void aTokenWithNoEmailSeesNoInvitationAndNoError() throws SQLException {
    clock.pin(NOW);
    inviteForAWeek(business("inv-none-owner", "Casa Rosa"), "inv.none@gmail.com");

    var response = list();
    response.then().statusCode(200);
    assertEquals("[]", response.asString().replaceAll("\\s", ""));
  }

  private void assertSeesNothingThenTheRightfulTokenSeesIt(String invited, String subject)
      throws SQLException {
    clock.pin(NOW);
    long tenant = business(subject + "-owner", "Casa Rosa");
    long id = inviteForAWeek(tenant, invited);

    var response = list();
    response.then().statusCode(200);
    assertEquals("[]", response.asString().replaceAll("\\s", ""));
    assertFalse(response.asString().contains(invited), response.asString());
    var rightful = invitations.open(rightful(invited));
    assertEquals(List.of(id), rightful.stream().map(r -> r.id()).toList());
  }

  @Test
  @TestSecurity(
      user = "inv-unverified",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "inv-unverified"),
        @Claim(key = "email", value = "inv.unverified@gmail.com"),
        @Claim(key = "email_verified", value = "false", type = ClaimType.BOOLEAN)
      })
  void anUnverifiedAddressSeesNothing() throws SQLException {
    assertSeesNothingThenTheRightfulTokenSeesIt("inv.unverified@gmail.com", "inv-unverified");
  }

  @Test
  @TestSecurity(
      user = "inv-no-verified-claim",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "inv-no-verified-claim"),
        @Claim(key = "email", value = "inv.noclaim@gmail.com")
      })
  void aTokenWithNoEmailVerifiedClaimSeesNothing() throws SQLException {
    assertSeesNothingThenTheRightfulTokenSeesIt("inv.noclaim@gmail.com", "inv-no-verified-claim");
  }

  @Test
  @TestSecurity(
      user = "inv-verified-text",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "inv-verified-text"),
        @Claim(key = "email", value = "inv.text@gmail.com"),
        @Claim(key = "email_verified", value = "true", type = ClaimType.STRING)
      })
  void theTextTrueIsNotTheJsonValueTrue() throws SQLException {
    assertSeesNothingThenTheRightfulTokenSeesIt("inv.text@gmail.com", "inv-verified-text");
  }

  @Test
  @TestSecurity(
      user = "inv-other-domain",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "inv-other-domain"),
        @Claim(key = "email", value = "inv.other@acme.example"),
        @Claim(key = "email_verified", value = "true", type = ClaimType.BOOLEAN)
      })
  void aVerifiedAddressGoogleIsNotAuthoritativeForSeesNothing() throws SQLException {
    clock.pin(NOW);
    long tenant = business("inv-other-domain-owner", "Casa Rosa");
    long id = inviteForAWeek(tenant, "inv.other@acme.example");

    var response = list();
    response.then().statusCode(200);
    assertEquals("[]", response.asString().replaceAll("\\s", ""));
    // The same address with an hd claim is the Workspace case above: it is claimable.
    var workspace =
        invitations.open(new Requests.TokenEmail("inv.other@acme.example", Boolean.TRUE, "acme.example"));
    assertEquals(List.of(id), workspace.stream().map(r -> r.id()).toList());
  }

  @Test
  @TestSecurity(
      user = "inv-dots",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "inv-dots"),
        @Claim(key = "email", value = "invdots@gmail.com"),
        @Claim(key = "email_verified", value = "true", type = ClaimType.BOOLEAN)
      })
  void anAddressThatDiffersOnlyByDotsIsAnotherAddress() throws SQLException {
    assertSeesNothingThenTheRightfulTokenSeesIt("inv.dots@gmail.com", "inv-dots");
  }

  @Test
  void aLookAlikeAddressOrAnotherAddressSeesNothingWhoeverSignedItInAndTheRightfulOneSeesIt()
      throws SQLException {
    clock.pin(NOW);
    long tenant = business("inv-alike-owner", "Casa Rosa");
    long id = inviteForAWeek(tenant, "inv.alike@gmail.com");
    for (String claimed :
        List.of(
            "invalike@gmail.com",
            "inv.al.ike@gmail.com",
            "inv.alike+shop@gmail.com",
            "inv.alike@gmail.com.evil.test",
            "inv.alike@notgmail.com",
            "inv.alike@gmail.co",
            "inv.alik@gmail.com",
            "x.inv.alike@gmail.com",
            "inv.alikе@gmail.com")) {
      for (String hd : new String[] {null, "evil.test"})
        assertEquals(
            List.of(),
            invitations.open(new Requests.TokenEmail(claimed, Boolean.TRUE, hd)),
            claimed + " hd=" + hd);
    }
    assertEquals(
        List.of(id),
        invitations.open(rightful("  INV.Alike@Gmail.COM ")).stream().map(r -> r.id()).toList());
  }

  /**
   * The caller's token cannot claim the invitation: it is not listed, accepting it is the plain 404,
   * nothing is written, and then the rightful claimant, whose token Google vouches for, joins it.
   */
  private void assertNotListedNotJoinableThenTheRightfulOneJoins(
      String invited, String subject, Requests.TokenEmail rightful) throws SQLException {
    clock.pin(NOW);
    long tenant = business(subject + "-owner", "Casa Rosa");
    long id = inviteForAWeek(tenant, invited);

    var listed = list();
    listed.then().statusCode(200);
    assertEquals("[]", listed.asString().replaceAll("\\s", ""));
    given()
        .basePath("")
        .post("/api/invitations/" + id + "/accept")
        .then()
        .statusCode(404)
        .body("detail", is("Not found"));
    try (Connection c = source.getConnection()) {
      assertEquals(1L, InvitationFixtures.invitations(c, tenant));
      assertEquals(
          0L,
          ((Number)
                  TestSql.one(c, "SELECT count(*) AS n FROM staff_member WHERE tenant_id = ?", tenant)
                      .get("n"))
              .longValue());
    }

    invitations.accept(subject + "-rightful", rightful, id);
    try (Connection c = source.getConnection()) {
      assertEquals(0L, InvitationFixtures.invitations(c, tenant));
    }
  }

  @Test
  @TestSecurity(
      user = "inv-hd-boolean",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "inv-hd-boolean"),
        @Claim(key = "email", value = "inv.hd.boolean@acme.example"),
        @Claim(key = "email_verified", value = "true", type = ClaimType.BOOLEAN),
        @Claim(key = "hd", value = "true", type = ClaimType.BOOLEAN)
      })
  void anHdClaimThatIsNotTextIsNoWorkspaceDomain() throws SQLException {
    assertNotListedNotJoinableThenTheRightfulOneJoins(
        "inv.hd.boolean@acme.example",
        "inv-hd-boolean",
        new Requests.TokenEmail("inv.hd.boolean@acme.example", Boolean.TRUE, "acme.example"));
  }

  @Test
  @TestSecurity(
      user = "inv-email-number",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "inv-email-number"),
        @Claim(key = "email", value = "12345", type = ClaimType.INTEGER),
        @Claim(key = "email_verified", value = "true", type = ClaimType.BOOLEAN),
        @Claim(key = "hd", value = "acme.example")
      })
  void anEmailClaimThatIsNotTextIsNoAddress() throws SQLException {
    assertNotListedNotJoinableThenTheRightfulOneJoins(
        "inv.email.number@acme.example",
        "inv-email-number",
        new Requests.TokenEmail("inv.email.number@acme.example", Boolean.TRUE, "acme.example"));
  }
}
