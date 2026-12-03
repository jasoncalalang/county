package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.*;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import org.junit.jupiter.api.Test;

/**
 * Removal takes the staff row and then the invitation row, the last lock of ADR 0015's order, so it
 * waits for a join that holds the invitation and cannot deadlock with it.
 */
@QuarkusTest
class StaffRemovalConcurrencyTest {
  @Inject AgroalDataSource source;

  @Test
  @TestSecurity(
      user = "remove-vs-join",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "remove-vs-join")})
  void aRemovalWaitsForAJoinHoldingTheInvitationThenFinishesAndTheJoinStands() throws Exception {
    long tenant;
    long member;
    long invitation;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "remove-vs-join");
      long user = TestOwners.addStaff(c, tenant, "remove-vs-join-member");
      TestSql.execute(c, "UPDATE app_user SET email = 'shared.address@gmail.com' WHERE id = ?", user);
      member =
          TestSql.id(TestSql.one(c, "SELECT id FROM staff_member WHERE user_id = ?", user));
      invitation = InvitationFixtures.inviteForAWeek(c, tenant, "shared.address@gmail.com");
    }

    // A join by another person, claiming the same address, holds the invitation and commits.
    var response =
        BlockedRequest.whileHeld(
            source,
            holder -> {
              TestSql.rows(
                  holder, "SELECT id FROM staff_invitation WHERE id = ? FOR UPDATE", invitation);
              long joiner =
                  TestSql.id(TestSql.one(holder, "INSERT INTO app_user DEFAULT VALUES RETURNING id"));
              TestSql.execute(
                  holder,
                  "INSERT INTO staff_member(tenant_id,user_id,invited_by_user_id) SELECT id, ?,"
                      + " owner_user_id FROM business WHERE id = ?",
                  joiner,
                  tenant);
              TestSql.execute(holder, "DELETE FROM staff_invitation WHERE id = ?", invitation);
            },
            true,
            () -> given().basePath("").delete("/api/staff/" + member));

    response.then().statusCode(204);
    try (Connection c = source.getConnection()) {
      assertEquals(
          1L,
          ((Number)
                  TestSql.one(c, "SELECT count(*) AS n FROM staff_member WHERE tenant_id = ?", tenant)
                      .get("n"))
              .longValue());
      assertEquals(0L, InvitationFixtures.invitations(c, tenant));
      assertEquals(
          0L,
          ((Number)
                  TestSql.one(c, "SELECT count(*) AS n FROM staff_member WHERE id = ?", member)
                      .get("n"))
              .longValue());
    }
  }
}
