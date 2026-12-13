package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.persistence.Invitations;

/** Inviting, joining and cancelling take the locks of ADR 0015, tested on real locks. */
@QuarkusTest
class InvitationConcurrencyTest {
  @Inject AgroalDataSource source;
  @Inject Invitations invitations;

  private static Response invite(String email) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body("{\"email\":\"" + email + "\"}")
        .post("/api/staff/invitations");
  }

  @Test
  @TestSecurity(
      user = "invite-waits",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "invite-waits")})
  void anInviteWaitsForTheBusinessRowAndThenWrites() throws Exception {
    long tenant;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "invite-waits");
    }

    var response =
        BlockedRequest.whileHeld(
            source,
            holder ->
                TestSql.rows(holder, "SELECT id FROM business WHERE id = ? FOR UPDATE", tenant),
            true,
            () -> invite("waited.for.the.lock@gmail.com"));

    response.then().statusCode(201);
    try (Connection c = source.getConnection()) {
      assertEquals(
          1L,
          ((Number)
                  TestSql.one(
                          c,
                          "SELECT count(*) AS n FROM staff_invitation WHERE tenant_id = ?",
                          tenant)
                      .get("n"))
              .longValue());
    }
  }

  @Test
  @TestSecurity(
      user = "invite-race-limit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "invite-race-limit")})
  void twoInvitesAtFortyNineMakeOneInvitationAndOneRefusal() throws Exception {
    long tenant;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "invite-race-limit");
      TestSql.requireTable(c, "staff_invitation");
      for (int i = 0; i < 49; i++)
        InvitationFixtures.inviteForAWeek(c, tenant, "race" + i + "@gmail.com");
    }

    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      CountDownLatch go = new CountDownLatch(1);
      List<Future<Response>> sent = new ArrayList<>();
      for (String address : List.of("last.one.a@gmail.com", "last.one.b@gmail.com"))
        sent.add(
            pool.submit(
                () -> {
                  go.await();
                  return invite(address);
                }));
      go.countDown();
      List<Integer> statuses = new ArrayList<>();
      for (var each : sent) statuses.add(each.get(30, TimeUnit.SECONDS).statusCode());
      assertEquals(List.of(201, 409), statuses.stream().sorted().toList());
    } finally {
      pool.shutdownNow();
    }
    try (Connection c = source.getConnection()) {
      assertEquals(
          50L,
          ((Number)
                  TestSql.one(
                          c,
                          "SELECT count(*) AS n FROM staff_invitation WHERE tenant_id = ?",
                          tenant)
                      .get("n"))
              .longValue());
    }
  }

  /** Holds the per-identity advisory lock that a first sign-in, a join and a create all take. */
  private static BlockedRequest.Held holdingTheIdentityLock(String subject) {
    return holder ->
        TestSql.rows(
            holder,
            "SELECT count(*) FROM pg_advisory_xact_lock(hashtextextended(?, 0))",
            "google:" + subject);
  }

  private static Response accept(long id) {
    return given().basePath("").post("/api/invitations/" + id + "/accept");
  }

  private long staffRows(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return ((Number)
              TestSql.one(c, "SELECT count(*) AS n FROM staff_member WHERE tenant_id = ?", tenant)
                  .get("n"))
          .longValue();
    }
  }

  private long invitationRows(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return InvitationFixtures.invitations(c, tenant);
    }
  }

  @Test
  @TestSecurity(
      user = "join-twice",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "join-twice"),
        @Claim(key = "email", value = "join.twice@gmail.com"),
        @Claim(key = "email_verified", value = "true", type = ClaimType.BOOLEAN)
      })
  void twoAcceptsByOneSubjectWaitForTheIdentityLockAndMakeOneStaffRow() throws Exception {
    long tenant;
    long id;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "join-twice-owner");
      id = InvitationFixtures.inviteForAWeek(c, tenant, "join.twice@gmail.com");
    }
    given().basePath("").get("/api/me").then().statusCode(200);

    var responses =
        BlockedRequest.whileHeldByAll(
            source,
            holdingTheIdentityLock("join-twice"),
            true,
            List.of(() -> accept(id), () -> accept(id)));

    assertEquals(
        List.of(204, 409),
        responses.stream().map(Response::statusCode).sorted().toList());
    assertEquals(1, staffRows(tenant));
    assertEquals(0, invitationRows(tenant));
  }

  @Test
  @TestSecurity(
      user = "join-vs-cancel",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "join-vs-cancel"),
        @Claim(key = "email", value = "join.cancel@gmail.com"),
        @Claim(key = "email_verified", value = "true", type = ClaimType.BOOLEAN)
      })
  void aJoinThatWaitedForTheInvitationFindsItCancelledAndIsNotFound() throws Exception {
    long tenant;
    long id;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "join-vs-cancel-owner");
      id = InvitationFixtures.inviteForAWeek(c, tenant, "join.cancel@gmail.com");
    }
    given().basePath("").get("/api/me").then().statusCode(200);

    // The owner's cancel holds the invitation, the join arrives, the cancel commits.
    var response =
        BlockedRequest.whileHeld(
            source,
            holder -> {
              TestSql.rows(holder, "SELECT id FROM staff_invitation WHERE id = ? FOR UPDATE", id);
              TestSql.execute(holder, "DELETE FROM staff_invitation WHERE id = ?", id);
            },
            true,
            () -> accept(id));

    response.then().statusCode(404).body("detail", org.hamcrest.Matchers.is("Not found"));
    assertEquals(0, staffRows(tenant));
    assertEquals(0, invitationRows(tenant));
  }

  @Test
  @TestSecurity(
      user = "join-vs-held",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "join-vs-held"),
        @Claim(key = "email", value = "join.held@gmail.com"),
        @Claim(key = "email_verified", value = "true", type = ClaimType.BOOLEAN)
      })
  void aJoinThatWaitedForTheInvitationJoinsWhenTheHolderLetsGo() throws Exception {
    long tenant;
    long id;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "join-vs-held-owner");
      id = InvitationFixtures.inviteForAWeek(c, tenant, "join.held@gmail.com");
    }
    given().basePath("").get("/api/me").then().statusCode(200);

    var response =
        BlockedRequest.whileHeld(
            source,
            holder ->
                TestSql.rows(holder, "SELECT id FROM staff_invitation WHERE id = ? FOR UPDATE", id),
            false,
            () -> accept(id));

    response.then().statusCode(204);
    assertEquals(1, staffRows(tenant));
    assertEquals(0, invitationRows(tenant));
  }

  @Test
  @TestSecurity(
      user = "join-vs-create",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "join-vs-create"),
        @Claim(key = "email", value = "join.create@gmail.com"),
        @Claim(key = "email_verified", value = "true", type = ClaimType.BOOLEAN)
      })
  void aJoinRacingACreateBySameSubjectLetsExactlyOneSucceed() throws Exception {
    long tenant;
    long id;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "join-vs-create-owner");
      id = InvitationFixtures.inviteForAWeek(c, tenant, "join.create@gmail.com");
    }
    given().basePath("").get("/api/me").then().statusCode(200);

    var responses =
        BlockedRequest.whileHeldByAll(
            source,
            holdingTheIdentityLock("join-vs-create"),
            true,
            List.of(
                () -> accept(id),
                () ->
                    given()
                        .basePath("")
                        .contentType("application/json")
                        .body("{\"name\":\"Own Shop\",\"cutoff\":\"16:00\",\"deliveryDays\":[1,2]}")
                        .post("/api/tenants")));

    int accepted = responses.get(0).statusCode();
    int created = responses.get(1).statusCode();
    assertTrue(
        (accepted == 204 && created == 409) || (accepted == 409 && created == 201),
        "accept " + accepted + ", create " + created);
    try (Connection c = source.getConnection()) {
      long staff =
          ((Number)
                  TestSql.one(
                          c,
                          "SELECT count(*) AS n FROM staff_member s JOIN external_identity e"
                              + " ON e.user_id = s.user_id WHERE e.subject = ?",
                          "join-vs-create")
                      .get("n"))
              .longValue();
      long owned =
          ((Number)
                  TestSql.one(
                          c,
                          "SELECT count(*) AS n FROM business b JOIN external_identity e"
                              + " ON e.user_id = b.owner_user_id WHERE e.subject = ?",
                          "join-vs-create")
                      .get("n"))
              .longValue();
      assertEquals(1, staff + owned);
    }
  }

  @Test
  @TestSecurity(
      user = "invite-limit-join",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "invite-limit-join")})
  void aJoinThatCommitsBetweenTheInvitesCountsDoesNotLetTheFiftyFirstIn() throws Exception {
    String address = "limit.race.joiner@gmail.com";
    long tenant;
    long open;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "invite-limit-join");
      TestSql.requireTable(c, "staff_invitation");
      for (int i = 0; i < 49; i++) TestOwners.addStaff(c, tenant, "invite-limit-join-" + i);
      open = InvitationFixtures.inviteForAWeek(c, tenant, address);
    }
    assertEquals(50L, people(tenant));

    // The owner invites a 51st address. The invite has counted the staff (49) when the invited
    // person joins and commits: 50 staff, no invitation. Whatever it counts next, the business is
    // full and the answer is the limit.
    CountStatementHook.beforeNextInvitationCount(
        () -> {
          ExecutorService other = Executors.newSingleThreadExecutor();
          try {
            other
                .submit(
                    () ->
                        invitations.accept(
                            "invite-limit-joiner",
                            new Requests.TokenEmail(address, Boolean.TRUE, null),
                            open))
                .get(30, TimeUnit.SECONDS);
          } catch (Exception e) {
            throw new IllegalStateException(e);
          } finally {
            other.shutdownNow();
          }
        });
    Response response;
    try {
      response = invite("fifty.first.race@gmail.com");
    } finally {
      assertFalse(CountStatementHook.disarm(), "The invite never counted invitations");
    }

    assertEquals(409, response.statusCode(), response.asString());
    assertEquals(50L, people(tenant));
    try (Connection c = source.getConnection()) {
      assertEquals(
          50L,
          ((Number)
                  TestSql.one(c, "SELECT count(*) AS n FROM staff_member WHERE tenant_id = ?", tenant)
                      .get("n"))
              .longValue());
    }
  }

  private long people(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return ((Number)
              TestSql.one(
                      c,
                      "SELECT (SELECT count(*) FROM staff_member WHERE tenant_id = ?)"
                          + " + (SELECT count(*) FROM staff_invitation WHERE tenant_id = ?) AS n",
                      tenant,
                      tenant)
                  .get("n"))
          .longValue();
    }
  }
}
