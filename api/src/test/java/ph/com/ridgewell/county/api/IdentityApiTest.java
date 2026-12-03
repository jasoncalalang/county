package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

@QuarkusTest
class IdentityApiTest {
  @Inject AgroalDataSource source;

  @Test
  @TestSecurity(
      user = "identity-first",
      roles = {"user"})
  @OidcSecurity(
      claims = {
        @Claim(key = "sub", value = "identity-first"),
        @Claim(key = "name", value = "County Owner"),
        @Claim(key = "email", value = "owner@example.test")
      })
  void firstSignInPersistsOneUserAndIdentityBeforeBusinessSetup() throws Exception {
    long id =
        given()
            .basePath("")
            .get("/api/me")
            .then()
            .statusCode(200)
            .body("tenant", nullValue())
            .body("user.displayName", equalTo("County Owner"))
            .body("user.email", equalTo("owner@example.test"))
            .extract()
            .jsonPath()
            .getLong("user.id");
    given().basePath("").get("/api/me").then().statusCode(200).body("user.id", equalTo((int) id));
    try (var c = source.getConnection();
        var s =
            c.prepareStatement(
                "SELECT count(*) FROM external_identity WHERE provider='google' AND"
                    + " subject='identity-first' AND user_id=?")) {
      s.setLong(1, id);
      try (var rs = s.executeQuery()) {
        rs.next();
        assertEquals(1, rs.getLong(1));
      }
    }
  }

  @Test
  @TestSecurity(
      user = "identity-business",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "identity-business")})
  void businessIsOwnedByPersistedUserAndSecondCreationConflicts() {
    long user =
        given()
            .basePath("")
            .get("/api/me")
            .then()
            .statusCode(200)
            .extract()
            .jsonPath()
            .getLong("user.id");
    String body =
        "{\"name\":\"Identity business\",\"cutoff\":\"16:00\",\"deliveryDays\":[1,2,3,4,5]}";
    long tenant =
        given()
            .basePath("")
            .contentType("application/json")
            .body(body)
            .post("/api/tenants")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    given()
        .basePath("")
        .get("/api/me")
        .then()
        .statusCode(200)
        .body("user.id", equalTo((int) user))
        .body("tenant.id", equalTo((int) tenant));
    given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .post("/api/tenants")
        .then()
        .statusCode(409);
  }

  @Test
  @TestSecurity(
      user = "identity-role-owner",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "identity-role-owner")})
  void meNamesTheOwnerAsOwnerOnceTheyHaveABusiness() {
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Role business\",\"cutoff\":\"16:00\",\"deliveryDays\":[1,2,3]}")
        .post("/api/tenants")
        .then()
        .statusCode(201);
    given()
        .basePath("")
        .get("/api/me")
        .then()
        .statusCode(200)
        .body("tenant.name", equalTo("Role business"))
        .body("role", equalTo("owner"));
  }

  @Test
  @TestSecurity(
      user = "identity-role-nobody",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "identity-role-nobody")})
  void meHasNoRoleForACallerWithNoBusiness() {
    given()
        .basePath("")
        .get("/api/me")
        .then()
        .statusCode(200)
        .body("tenant", nullValue())
        .body("$", hasKey("role"))
        .body("role", nullValue());
  }

  @Test
  @TestSecurity(
      user = "identity-role-staff",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "identity-role-staff")})
  void meGivesAStaffMemberTheBusinessTheyBelongToAndTheRoleStaff() throws Exception {
    long tenant;
    long staff;
    try (var c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "identity-role-staff-owner");
      staff = TestOwners.addStaff(c, tenant, "identity-role-staff");
    }
    given()
        .basePath("")
        .get("/api/me")
        .then()
        .statusCode(200)
        .body("user.id", equalTo((int) staff))
        .body("tenant.id", equalTo((int) tenant))
        .body("tenant.name", equalTo("Fixture business"))
        .body("role", equalTo("staff"));
  }

  @Test
  @TestSecurity(
      user = "identity-member-bad-body",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "identity-member-bad-body")})
  void aMemberWhoSendsAnInvalidBodyIsToldWhatIsWrongBeforeTheyAreToldTheyBelong()
      throws Exception {
    try (var c = source.getConnection()) {
      TestOwners.createBusiness(c, "identity-member-bad-body");
    }
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Mine\",\"cutoff\":\"25:00\",\"deliveryDays\":[1]}")
        .post("/api/tenants")
        .then()
        .statusCode(422)
        .contentType("application/problem+json")
        .body("errors.cutoff", notNullValue());
  }

  @Test
  @TestSecurity(
      user = "identity-staff-creates",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "identity-staff-creates")})
  void aStaffMemberCannotSetUpABusinessOfTheirOwn() throws Exception {
    long tenant;
    long staff;
    try (var c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "identity-staff-creates-owner");
      staff = TestOwners.addStaff(c, tenant, "identity-staff-creates");
    }
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Mine\",\"cutoff\":\"16:00\",\"deliveryDays\":[1,2,3]}")
        .post("/api/tenants")
        .then()
        .statusCode(409)
        .contentType("application/problem+json")
        .body("detail", equalTo("You already belong to a business"));
    try (var c = source.getConnection();
        var s = c.prepareStatement("SELECT count(*) FROM business WHERE owner_user_id = ?")) {
      s.setLong(1, staff);
      try (var rs = s.executeQuery()) {
        rs.next();
        assertEquals(0, rs.getLong(1));
      }
    }
    given()
        .basePath("")
        .get("/api/me")
        .then()
        .statusCode(200)
        .body("tenant.id", equalTo((int) tenant))
        .body("role", equalTo("staff"));
  }

  @Test
  @TestSecurity(
      user = "identity-owner-creates-twice",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "identity-owner-creates-twice")})
  void anOwnersSecondBusinessIsStillAConflictAndKeepsTheFirst() {
    String body = "{\"name\":\"First\",\"cutoff\":\"16:00\",\"deliveryDays\":[1,2,3]}";
    long first =
        given()
            .basePath("")
            .contentType("application/json")
            .body(body)
            .post("/api/tenants")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    given()
        .basePath("")
        .contentType("application/json")
        .body(body.replace("First", "Second"))
        .post("/api/tenants")
        .then()
        .statusCode(409);
    given()
        .basePath("")
        .get("/api/me")
        .then()
        .statusCode(200)
        .body("tenant.id", equalTo((int) first))
        .body("tenant.name", equalTo("First"))
        .body("role", equalTo("owner"));
  }
}
