package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Inviting, joining and cancelling take the locks of ADR 0015, tested on real locks. */
@QuarkusTest
class InvitationConcurrencyTest {
  @Inject AgroalDataSource source;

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
        TestSql.execute(
            c,
            "INSERT INTO staff_invitation(tenant_id, email, invited_by_user_id, invited_at,"
                + " expires_at) SELECT id, ?, owner_user_id, now(), now() + interval '7 days'"
                + " FROM business WHERE id = ?",
            "race" + i + "@gmail.com",
            tenant);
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
}
