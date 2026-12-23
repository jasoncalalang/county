package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ph.com.ridgewell.county.TestClock.manila;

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
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.persistence.Invitations;

/**
 * What the staff changes record (plan PI6, F1 to F4, P2): who invited, cancelled, joined and
 * removed, by user id and invitation id, and never an address or a name.
 */
@QuarkusTest
class AuditStaffApiTest {
  private static final Instant AT = manila("2026-12-23T15:00:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;
  @Inject Invitations invitations;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private long business(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestOwners.createBusiness(c, subject);
    }
  }

  private List<Map<String, Object>> entries(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.entries(c, tenant);
    }
  }

  private List<String> actions(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.actions(c, tenant);
    }
  }

  private long owner(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.owner(c, tenant);
    }
  }

  private long userOf(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return ((Number)
              TestSql.one(c, "SELECT user_id FROM external_identity WHERE subject = ?", subject)
                  .get("user_id"))
          .longValue();
    }
  }

  private long inviteForAWeek(long tenant, String email) throws SQLException {
    try (Connection c = source.getConnection()) {
      return InvitationFixtures.inviteForAWeek(c, tenant, email);
    }
  }

  private static Response invite(String email) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body("{\"email\":\"" + email + "\"}")
        .post("/api/staff/invitations");
  }

  @Test
  @TestSecurity(
      user = "audit-staff-invite",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-staff-invite")})
  void anInviteAndItsRenewalAreEachRecordedWithTheInvitationsIdAndARefusalIsNot()
      throws SQLException {
    long tenant = business("audit-staff-invite");
    clock.pin(AT);
    long id = invite("ana.audit@gmail.com").then().statusCode(201).extract().jsonPath().getLong("id");
    invite("Ana.Audit@Gmail.com").then().statusCode(200);
    invite("not an address").then().statusCode(422);
    try (Connection c = source.getConnection()) {
      for (int i = 1; i < 50; i++) InvitationFixtures.inviteForAWeek(c, tenant, "full" + i + "@gmail.com");
    }
    invite("one.too.many@gmail.com").then().statusCode(409);
    var entries = entries(tenant);
    assertEquals(List.of("staff_invited", "staff_invited"), actions(tenant));
    for (var entry : entries) {
      assertEquals(id, AuditRows.id(entry, "invitation_id"));
      assertEquals(owner(tenant), AuditRows.id(entry, "actor_user_id"));
      assertEquals(AT, AuditCatalogApiTest.at(entry));
      try (Connection c = source.getConnection()) {
        assertEquals(List.of(), AuditRows.changes(c, TestSql.id(entry)));
      }
    }
  }

  @Test
  @TestSecurity(
      user = "audit-staff-cancel",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-staff-cancel")})
  void aCancelIsRecordedWithTheInvitationsIdAndAnUnknownOneIsNot() throws SQLException {
    long tenant = business("audit-staff-cancel");
    long id = inviteForAWeek(tenant, "cancel.audit@gmail.com");
    clock.pin(AT);
    given().basePath("").delete("/api/staff/invitations/" + id).then().statusCode(204);
    given().basePath("").delete("/api/staff/invitations/" + id).then().statusCode(404);
    assertEquals(List.of("staff_invitation_cancelled"), actions(tenant));
    var entry = entries(tenant).getFirst();
    assertEquals(id, AuditRows.id(entry, "invitation_id"));
    assertEquals(owner(tenant), AuditRows.id(entry, "actor_user_id"));
    assertEquals(AT, AuditCatalogApiTest.at(entry));
  }

  @Test
  @TestSecurity(
      user = "audit-staff-join",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "audit-staff-join"),
        @Claim(key = "name", value = "Ramon Audit"),
        @Claim(key = "email", value = "ramon.audit@gmail.com"),
        @Claim(key = "email_verified", value = "true", type = ClaimType.BOOLEAN)
      })
  void aJoinIsRecordedInTheInvitingBusinessAsTheJoinersAndARefusedAcceptNowhere()
      throws SQLException {
    long inviting = business("audit-staff-join-owner");
    long other = business("audit-staff-join-other");
    long id = inviteForAWeek(inviting, "ramon.audit@gmail.com");
    long elsewhere = inviteForAWeek(other, "ramon.audit@gmail.com");
    long stranger = inviteForAWeek(other, "someone.else@gmail.com");
    clock.pin(AT);
    given().basePath("").post("/api/invitations/" + Long.MAX_VALUE + "/accept").then().statusCode(404);
    given().basePath("").post("/api/invitations/" + stranger + "/accept").then().statusCode(404);
    given().basePath("").post("/api/invitations/" + id + "/accept").then().statusCode(204);
    given().basePath("").post("/api/invitations/" + elsewhere + "/accept").then().statusCode(409);
    assertEquals(List.of("staff_joined"), actions(inviting));
    assertEquals(List.of(), entries(other));
    var entry = entries(inviting).getFirst();
    assertEquals(userOf("audit-staff-join"), AuditRows.id(entry, "actor_user_id"));
    assertEquals(id, AuditRows.id(entry, "invitation_id"));
    assertEquals(AT, AuditCatalogApiTest.at(entry));
  }

  /** A staff member of the business with a known address and name; their staff row's id. */
  private long member(long tenant, String subject, String email, String name) throws SQLException {
    try (Connection c = source.getConnection()) {
      long user = TestOwners.addStaff(c, tenant, subject);
      TestSql.execute(c, "UPDATE app_user SET email = ?, display_name = ? WHERE id = ?", email, name, user);
      return TestSql.id(
          TestSql.one(c, "SELECT id FROM staff_member WHERE tenant_id = ? AND user_id = ?", tenant, user));
    }
  }

  @Test
  @TestSecurity(
      user = "audit-staff-remove",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-staff-remove")})
  void aRemovalRecordsTheRemovedUserAndEachInvitationItWithdrawsAtOneInstant()
      throws SQLException {
    long tenant = business("audit-staff-remove");
    long row = member(tenant, "audit-staff-remove-member", "luz.audit@gmail.com", "Luz Audit");
    long withdrawn = inviteForAWeek(tenant, "luz.audit@gmail.com");
    // The clock is not pinned: two reads of it would differ.
    given().basePath("").delete("/api/staff/" + Long.MAX_VALUE).then().statusCode(404);
    given().basePath("").delete("/api/staff/" + row).then().statusCode(204);
    given().basePath("").delete("/api/staff/" + row).then().statusCode(404);
    assertEquals(List.of("staff_removed", "staff_invitation_cancelled"), actions(tenant));
    var entries = entries(tenant);
    assertEquals(userOf("audit-staff-remove-member"), AuditRows.id(entries.get(0), "staff_user_id"));
    assertEquals(withdrawn, AuditRows.id(entries.get(1), "invitation_id"));
    for (var entry : entries) assertEquals(owner(tenant), AuditRows.id(entry, "actor_user_id"));
    assertEquals(AuditCatalogApiTest.at(entries.get(0)), AuditCatalogApiTest.at(entries.get(1)));
  }

  @Test
  @TestSecurity(
      user = "audit-staff-private",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-staff-private")})
  void theLogHoldsNoAddressOrNameOfAnyoneInvitedOrOnTheStaff() throws SQLException {
    long tenant = business("audit-staff-private");
    long cancelled =
        invite("Paz.Private@gmail.com").then().statusCode(201).extract().jsonPath().getLong("id");
    invite("paz.private@gmail.com").then().statusCode(200);
    given().basePath("").delete("/api/staff/invitations/" + cancelled).then().statusCode(204);
    long joining =
        invite("nilo.private@gmail.com").then().statusCode(201).extract().jsonPath().getLong("id");
    invitations.accept(
        "audit-staff-private-joiner",
        new Requests.TokenEmail("nilo.private@gmail.com", Boolean.TRUE, null, "Nilo Privado"),
        joining);
    long row = member(tenant, "audit-staff-private-member", "tess.private@gmail.com", "Tess Privada");
    invite("tess.private@gmail.com").then().statusCode(201);
    given().basePath("").delete("/api/staff/" + row).then().statusCode(204);
    assertEquals(8, entries(tenant).size());

    List<String> secrets =
        List.of("paz.private", "nilo.private", "tess.private", "Nilo", "Privado", "Tess", "Privada", "@");
    try (Connection c = source.getConnection()) {
      var stored =
          TestSql.rows(
              c,
              "SELECT e.action, c.field, c.from_value, c.to_value FROM audit_entry e"
                  + " LEFT JOIN audit_change c ON c.entry_id = e.id WHERE e.tenant_id = ?",
              tenant);
      for (var values : stored)
        for (Object value : values.values())
          for (String secret : secrets)
            assertTrue(
                value == null || !value.toString().toLowerCase().contains(secret.toLowerCase()),
                "the log holds " + secret);
    }
  }
}
