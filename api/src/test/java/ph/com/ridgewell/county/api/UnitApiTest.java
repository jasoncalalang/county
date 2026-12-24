package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;

/** The owner's own units (plan PI9, N0 to N6). */
@QuarkusTest
class UnitApiTest {
  @Inject AgroalDataSource source;

  static Response units() {
    return given().basePath("").get("/api/units");
  }

  private long business(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestOwners.createBusiness(c, subject);
    }
  }

  // N0
  @Test
  @TestSecurity(
      user = "units-list",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "units-list")})
  void theListHasTheActiveUnitsByNameThenTheRetiredOnes() throws SQLException {
    long tenant = business("units-list");
    units()
        .then()
        .statusCode(200)
        .body("name", contains("kg", "pack", "pc"))
        .body("fractional", contains(true, false, false))
        .body("active", contains(true, true, true))
        .body("[0].size()", is(4))
        .body("[0].id", notNullValue());
    try (Connection c = source.getConnection()) {
      UnitFixtures.unit(c, tenant, "tray", false);
      long box = UnitFixtures.unit(c, tenant, "box", false);
      UnitFixtures.unit(c, tenant, "crate", false);
      TestSql.execute(
          c, "UPDATE unit SET active = false WHERE id = ? OR name = 'kg' AND tenant_id = ?", box, tenant);
    }
    units()
        .then()
        .statusCode(200)
        .body("name", contains("crate", "pack", "pc", "tray", "box", "kg"))
        .body("active", contains(true, true, true, true, false, false));
  }

  // N0
  @Test
  @TestSecurity(
      user = "units-new-business",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "units-new-business")})
  void aBusinessTheApiMakesStartsWithTheThreeWithNoHelpFromTheOldReleasesTrigger()
      throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "ALTER TABLE business DISABLE TRIGGER business_seed_units");
      try {
        given()
            .basePath("")
            .contentType("application/json")
            .body(AccessTable.validBody("POST tenants"))
            .post("/api/tenants")
            .then()
            .statusCode(201);
      } finally {
        TestSql.execute(c, "ALTER TABLE business ENABLE TRIGGER business_seed_units");
      }
    }
    units()
        .then()
        .statusCode(200)
        .body("name", contains("kg", "pack", "pc"))
        .body("fractional", contains(true, false, false));
  }
}
