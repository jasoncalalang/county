package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.persistence.OrderActions;
import ph.com.ridgewell.county.persistence.Staff;

/** The owner's side of staff: listing them and inviting an address (ADR 0022). */
@QuarkusTest
class StaffApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;
  @Inject Staff staff;
  @Inject OrderActions actions;

  private static final String JSON = "application/json";
  private static final String BAD_FORM = "Enter an email address such as maria@gmail.com";
  private static final String LIMIT = "A business can have at most 50 staff and open invitations";

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private static Response invite(String email) {
    return inviteBody("{\"email\":\"" + email + "\"}");
  }

  private static Response inviteBody(String body) {
    return given().basePath("").contentType(JSON).body(body).post("/api/staff/invitations");
  }

  private long business(String ownerSubject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestOwners.createBusiness(c, ownerSubject);
    }
  }

  private long count(String sql, Object... args) throws SQLException {
    try (Connection c = source.getConnection()) {
      return ((Number) TestSql.one(c, sql, args).get("n")).longValue();
    }
  }

  private long invitations(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return InvitationFixtures.invitations(c, tenant);
    }
  }

  private long ownerOf(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.id(
          TestSql.one(c, "SELECT owner_user_id AS id FROM business WHERE id = ?", tenant));
    }
  }

  @Test
  @TestSecurity(
      user = "staff-invite",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "staff-invite")})
  void invitingAnAddressStoresItInCanonicalFormForSevenDaysAndCreatesNoUser() throws SQLException {
    long tenant = business("staff-invite");
    Instant now = Instant.parse("2026-12-03T02:00:00Z");
    clock.pin(now);
    long users = count("SELECT count(*) AS n FROM app_user");

    var created =
        invite("  Ana.Cruz+Shop@Gmail.COM \\t")
            .then()
            .statusCode(201)
            .contentType("application/json")
            .body("id", greaterThan(0))
            .body("email", is("ana.cruz+shop@gmail.com"))
            .body("invitedAt", is(now.toString()))
            .body("expiresAt", is(now.plus(Duration.ofDays(7)).toString()))
            .body("size()", is(4))
            .extract()
            .jsonPath();

    given()
        .basePath("")
        .get("/api/staff")
        .then()
        .statusCode(200)
        .body("staff", hasSize(0))
        .body("invitations", hasSize(1))
        .body("invitations[0].id", is(created.getInt("id")))
        .body("invitations[0].email", is("ana.cruz+shop@gmail.com"))
        .body("invitations[0].invitedAt", is(now.toString()))
        .body("invitations[0].expiresAt", is(now.plus(Duration.ofDays(7)).toString()));
    assertEquals(users, count("SELECT count(*) AS n FROM app_user"));
    try (Connection c = source.getConnection()) {
      var row =
          TestSql.one(
              c,
              "SELECT tenant_id, invited_by_user_id FROM staff_invitation WHERE id = ?",
              created.getLong("id"));
      assertEquals(tenant, ((Number) row.get("tenant_id")).longValue());
      assertEquals(ownerOf(tenant), ((Number) row.get("invited_by_user_id")).longValue());
    }
  }

  @Test
  @TestSecurity(
      user = "staff-renew",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "staff-renew")})
  void invitingTheSameAddressAgainRenewsTheInvitationFromTheLaterTime() throws SQLException {
    long tenant = business("staff-renew");
    Instant first = Instant.parse("2026-12-03T02:00:00Z");
    Instant later = first.plus(Duration.ofDays(3));
    clock.pin(first);
    long id = invite("ana.cruz@gmail.com").then().statusCode(201).extract().jsonPath().getLong("id");

    clock.pin(later);
    invite("  ANA.Cruz@gmail.com  ")
        .then()
        .statusCode(200)
        .body("id", is((int) id))
        .body("email", is("ana.cruz@gmail.com"))
        .body("invitedAt", is(later.toString()))
        .body("expiresAt", is(later.plus(Duration.ofDays(7)).toString()));

    assertEquals(1, invitations(tenant));
    given()
        .basePath("")
        .get("/api/staff")
        .then()
        .body("invitations", hasSize(1))
        .body("invitations[0].expiresAt", is(later.plus(Duration.ofDays(7)).toString()));
  }

  @Test
  @TestSecurity(
      user = "staff-invite-bad",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "staff-invite-bad")})
  void anAddressThatIsNotPlainAsciiIsRefusedOnEmailWithoutRepeatingIt() throws SQLException {
    long tenant = business("staff-invite-bad");
    String long255 = "a".repeat(64) + "@" + "b".repeat(186) + ".com";
    assertEquals(255, long255.length());
    // The body as JSON text; each leak is a fragment of the input the answer must not repeat.
    List<List<String>> cases =
        List.of(
            List.of("{}", "xxx"),
            List.of("{\"email\":null}", "xxx"),
            List.of("{\"email\":\"\"}", "xxx"),
            List.of("{\"email\":\"   \"}", "xxx"),
            List.of("{\"email\":\"" + long255 + "\"}", "bbbbbbbbbbbbbbbb"),
            List.of("{\"email\":\"maria.gmail.com\"}", "maria.gmail"),
            List.of("{\"email\":\"nad\\u0443a@gmail.com\"}", "nad"),
            List.of("{\"email\":\"qwe\\u0000rty@gmail.com\"}", "qwe"),
            List.of("{\"email\":\"asd\\nfgh@gmail.com\"}", "asd"),
            List.of("{\"email\":\"<script>alert(1)</script>\"}", "script"),
            List.of("{\"email\":\"two@@gmail.com\"}", "two@@"));
    for (var each : cases) {
      var response = inviteBody(each.get(0));
      response
          .then()
          .statusCode(422)
          .contentType("application/problem+json")
          .body("errors", hasKey("email"))
          .body("errors.email", is(BAD_FORM))
          .body("errors.size()", is(1));
      assertFalse(response.asString().contains(each.get(1)), each.get(0));
    }
    assertEquals(0, invitations(tenant));
    invite("rightful.invite@gmail.com").then().statusCode(201);
  }

  @Test
  @TestSecurity(
      user = "staff-invite-extra",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "staff-invite-extra")})
  void roleTenantAndExpiryInTheBodyAreIgnored() throws SQLException {
    long tenant = business("staff-invite-extra");
    long other = business("staff-invite-extra-other");
    Instant now = Instant.parse("2026-12-03T02:00:00Z");
    clock.pin(now);

    var created =
        inviteBody(
                "{\"email\":\"extra.fields@gmail.com\",\"role\":\"owner\",\"tenantId\":"
                    + other
                    + ",\"expiresAt\":\"2099-01-01T00:00:00Z\",\"invitedAt\":\"2000-01-01T00:00:00Z\","
                    + "\"invitedByUserId\":1}")
            .then()
            .statusCode(201)
            .body("expiresAt", is(now.plus(Duration.ofDays(7)).toString()))
            .body("invitedAt", is(now.toString()))
            .extract()
            .jsonPath();

    assertEquals(1, invitations(tenant));
    assertEquals(0, invitations(other));
    try (Connection c = source.getConnection()) {
      assertEquals(
          ownerOf(tenant),
          ((Number)
                  TestSql.one(
                          c,
                          "SELECT invited_by_user_id AS v FROM staff_invitation WHERE id = ?",
                          created.getLong("id"))
                      .get("v"))
              .longValue());
    }
  }

  @Test
  @TestSecurity(
      user = "staff-limit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "staff-limit")})
  void aBusinessHasAtMostFiftyStaffAndInvitationsAndARenewalStillWorks() throws SQLException {
    long tenant = business("staff-limit");
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "staff_invitation");
      for (int i = 0; i < 19; i++) TestOwners.addStaff(c, tenant, "staff-limit-member-" + i);
      for (int i = 0; i < 29; i++)
        InvitationFixtures.inviteForAWeek(c, tenant, "seed" + i + "@gmail.com");
      // An expired invitation still counts until the owner cancels it.
      InvitationFixtures.inviteExpired(c, tenant, "expired.seed@gmail.com");
    }
    assertEquals(49, count("SELECT (SELECT count(*) FROM staff_member WHERE tenant_id = ?)"
        + " + (SELECT count(*) FROM staff_invitation WHERE tenant_id = ?) AS n", tenant, tenant));

    invite("fiftieth@gmail.com").then().statusCode(201);
    var refused = invite("fifty.first@gmail.com");
    refused
        .then()
        .statusCode(409)
        .contentType("application/problem+json")
        .body("detail", is(LIMIT));
    assertFalse(refused.asString().contains("fifty.first"), refused.asString());
    assertEquals(31, invitations(tenant));

    invite("seed0@gmail.com").then().statusCode(200);
    invite("EXPIRED.seed@gmail.com").then().statusCode(200);
    assertEquals(31, invitations(tenant));
    invite("fifty.first@gmail.com").then().statusCode(409);
  }

  @Test
  @TestSecurity(
      user = "staff-invite-alike",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "staff-invite-alike")})
  void inviteAnswersTheSameWhateverTheAddressIs() throws SQLException {
    long tenant = business("staff-invite-alike");
    long otherTenant = business("staff-invite-alike-other");
    try (Connection c = source.getConnection()) {
      long staff = TestOwners.addStaff(c, tenant, "staff-invite-alike-staff");
      long stranger = TestSql.id(TestSql.one(c, "INSERT INTO app_user DEFAULT VALUES RETURNING id"));
      TestSql.execute(c, "UPDATE app_user SET email = ? WHERE id = ?", "this.staff@gmail.com", staff);
      TestSql.execute(c, "UPDATE app_user SET email = ? WHERE id = ?", "county.user@gmail.com", stranger);
      TestSql.execute(
          c, "UPDATE app_user SET email = ? WHERE id = ?", "this.owner@gmail.com", ownerOf(tenant));
      TestSql.execute(
          c, "UPDATE app_user SET email = ? WHERE id = ?", "other.owner@gmail.com", ownerOf(otherTenant));
    }
    long users = count("SELECT count(*) AS n FROM app_user");

    Set<String> shapes = new TreeSet<>();
    for (String address :
        List.of(
            "nobody.known@gmail.com",
            "county.user@gmail.com",
            "other.owner@gmail.com",
            "this.owner@gmail.com",
            "this.staff@gmail.com")) {
      Response response = invite(address);
      response.then().statusCode(201);
      Map<String, Object> body = response.jsonPath().getMap("$");
      shapes.add(new TreeSet<>(body.keySet()).toString());
      assertEquals(address, body.get("email"));
    }
    assertEquals(Set.of("[email, expiresAt, id, invitedAt]"), shapes);
    assertEquals(5, invitations(tenant));
    assertEquals(0, invitations(otherTenant));
    assertEquals(users, count("SELECT count(*) AS n FROM app_user"));
  }

  @Test
  @TestSecurity(
      user = "staff-cancel",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "staff-cancel")})
  void cancellingAnInvitationDeletesItAndCancellingItAgainIsNotFound() throws SQLException {
    long tenant = business("staff-cancel");
    long first = invite("first.cancel@gmail.com").then().statusCode(201).extract().jsonPath().getLong("id");
    long second = invite("second.cancel@gmail.com").then().statusCode(201).extract().jsonPath().getLong("id");

    var gone = given().basePath("").delete("/api/staff/invitations/" + first);
    gone.then().statusCode(204);
    assertEquals("", gone.asString());
    assertEquals(
        0,
        count("SELECT count(*) AS n FROM staff_invitation WHERE id = ?", first));
    given()
        .basePath("")
        .get("/api/staff")
        .then()
        .body("invitations", hasSize(1))
        .body("invitations[0].id", is((int) second));

    given()
        .basePath("")
        .delete("/api/staff/invitations/" + first)
        .then()
        .statusCode(404)
        .contentType("application/problem+json")
        .body("detail", is("Not found"));
    given()
        .basePath("")
        .delete("/api/staff/invitations/" + Long.MAX_VALUE)
        .then()
        .statusCode(404)
        .body("detail", is("Not found"));
    assertEquals(1, invitations(tenant));
  }

  @Test
  @TestSecurity(
      user = "staff-cancel-expired",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "staff-cancel-expired")})
  void anExpiredInvitationStaysListedUntilTheOwnerCancelsIt() throws SQLException {
    long tenant = business("staff-cancel-expired");
    long id;
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "staff_invitation");
      InvitationFixtures.inviteExpired(c, tenant, "long.expired@gmail.com");
      id = TestSql.id(TestSql.one(c, "SELECT id FROM staff_invitation WHERE tenant_id = ?", tenant));
    }
    given()
        .basePath("")
        .get("/api/staff")
        .then()
        .body("invitations", hasSize(1))
        .body("invitations[0].id", is((int) id));

    given().basePath("").delete("/api/staff/invitations/" + id).then().statusCode(204);
    assertEquals(0, invitations(tenant));
  }

  /** The id of the staff row of a user who is staff of the business. */
  private long staffRow(long tenant, long user) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.id(
          TestSql.one(
              c, "SELECT id FROM staff_member WHERE tenant_id = ? AND user_id = ?", tenant, user));
    }
  }

  /**
   * A staff member of the business whose staff row has a chosen id, far above any user id, so no
   * staff row can share an id with the owner's user.
   */
  private long staffRowNumbered(long tenant, String subject, long id) throws SQLException {
    try (Connection c = source.getConnection()) {
      long user = TestOwners.addStaff(c, tenant, subject);
      TestSql.execute(
          c, "UPDATE staff_member SET id = ? WHERE tenant_id = ? AND user_id = ?", id, tenant, user);
      return id;
    }
  }

  @Test
  @TestSecurity(
      user = "staff-remove",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "staff-remove")})
  void removingAStaffMemberDeletesTheirRowAndRemovingThemAgainOrAnythingElseIsNotFound()
      throws SQLException {
    long tenant = business("staff-remove");
    long owner = ownerOf(tenant);
    long first = staffRowNumbered(tenant, "staff-remove-first", owner + 1_000_000);
    long second = staffRowNumbered(tenant, "staff-remove-second", owner + 1_000_001);
    given().basePath("").get("/api/staff").then().body("staff", hasSize(2));

    var gone = given().basePath("").delete("/api/staff/" + first);
    gone.then().statusCode(204);
    assertEquals("", gone.asString());
    assertEquals(0, count("SELECT count(*) AS n FROM staff_member WHERE id = ?", first));
    given()
        .basePath("")
        .get("/api/staff")
        .then()
        .body("staff", hasSize(1))
        .body("staff[0].id", is((int) second));

    // Again, an unknown id, and the owner's own user id (the owner is not a staff row) are one 404.
    for (long id : new long[] {first, Long.MAX_VALUE, owner})
      given()
          .basePath("")
          .delete("/api/staff/" + id)
          .then()
          .statusCode(404)
          .contentType("application/problem+json")
          .body("detail", is("Not found"));
    assertEquals(1, count("SELECT count(*) AS n FROM staff_member WHERE tenant_id = ?", tenant));
    assertEquals(owner, ownerOf(tenant));
  }

  @Test
  @TestSecurity(
      user = "staff-removed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "staff-removed")})
  void aRemovedMembersNextCallIsNotFoundAndTheyHaveNoBusiness() throws SQLException {
    long tenant = business("staff-removed-owner");
    long member;
    try (Connection c = source.getConnection()) {
      member = TestOwners.addStaff(c, tenant, "staff-removed");
    }
    long row = staffRow(tenant, member);
    given().basePath("").get("/api/orders").then().statusCode(200);
    given().basePath("").get("/api/me").then().body("role", is("staff"));

    staff.remove("staff-removed-owner", row);

    given()
        .basePath("")
        .get("/api/orders")
        .then()
        .statusCode(404)
        .body("detail", is("Not found"));
    given()
        .basePath("")
        .get("/api/me")
        .then()
        .statusCode(200)
        .body("tenant", nullValue())
        .body("role", nullValue());
    var again = assertThrows(Refusal.class, () -> staff.remove("staff-removed-owner", row));
    assertEquals(Refusal.Kind.NOT_FOUND, again.kind());
  }

  @Test
  @TestSecurity(
      user = "staff-remove-events",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "staff-remove-events")})
  void aRemovedMembersOrderEventsStillShowTheirName() throws SQLException {
    long order;
    long row;
    try (Connection c = source.getConnection()) {
      var shop = DiscrepancyFixtures.shop(c, "staff-remove-events");
      long member = TestOwners.addStaff(c, shop.tenant(), "staff-remove-events-member");
      TestSql.execute(c, "UPDATE app_user SET display_name = 'Ramon Cruz' WHERE id = ?", member);
      order =
          DiscrepancyFixtures.order(c, shop, shop.rosa(), "placed", DiscrepancyFixtures.ham(shop, "2"))
              .id();
      row = staffRow(shop.tenant(), member);
    }
    actions.confirm("staff-remove-events-member", order);

    given().basePath("").delete("/api/staff/" + row).then().statusCode(204);

    given()
        .basePath("")
        .get("/api/orders/" + order)
        .then()
        .statusCode(200)
        .body("events.actorName", contains("Ramon Cruz"))
        .body("events.actorRole", contains("staff"));
  }

  @Test
  @TestSecurity(
      user = "staff-list-fields",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "staff-list-fields")})
  void theStaffListShowsEachMembersIdNameAddressAndWhenTheyJoinedOldestFirst() throws SQLException {
    long tenant = business("staff-list-fields");
    long later;
    long earlier;
    try (Connection c = source.getConnection()) {
      long first = TestOwners.addStaff(c, tenant, "staff-list-fields-later");
      long second = TestOwners.addStaff(c, tenant, "staff-list-fields-earlier");
      TestSql.execute(
          c,
          "UPDATE app_user SET display_name = 'Ramon Cruz', email = 'ramon.cruz@gmail.com'"
              + " WHERE id = ?",
          second);
      TestSql.execute(c, "UPDATE staff_member SET joined_at = '2026-12-02T03:04:05Z' WHERE user_id = ?", first);
      TestSql.execute(c, "UPDATE staff_member SET joined_at = '2026-12-01T06:07:08Z' WHERE user_id = ?", second);
      later = staffRow(tenant, first);
      earlier = staffRow(tenant, second);
    }

    given()
        .basePath("")
        .get("/api/staff")
        .then()
        .statusCode(200)
        .body("staff", hasSize(2))
        .body("staff[0].id", is((int) earlier))
        .body("staff[0].displayName", is("Ramon Cruz"))
        .body("staff[0].email", is("ramon.cruz@gmail.com"))
        .body("staff[0].joinedAt", is("2026-12-01T06:07:08Z"))
        .body("staff[1].id", is((int) later))
        .body("staff[1].displayName", nullValue())
        .body("staff[1].email", nullValue())
        .body("staff[1].joinedAt", is("2026-12-02T03:04:05Z"));
  }
}
