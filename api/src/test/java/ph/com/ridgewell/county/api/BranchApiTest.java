package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The branches of a business over HTTP (plan PI15, B-BR1 to B-BR6). */
@QuarkusTest
class BranchApiTest {
  @Inject AgroalDataSource source;

  // B-BR1
  @Test
  @TestSecurity(
      user = "branch-new",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-new")})
  void aNewBusinessHasOneOpenBranchWithItsCutoffAndDays() {
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Santos\",\"cutoff\":\"15:30\",\"deliveryDays\":[2,4]}")
        .post("/api/tenants")
        .then()
        .statusCode(201);
    BranchApi.list()
        .then()
        .statusCode(200)
        .body("name", contains("Main"))
        .body("cutoff", contains("15:30:00"))
        .body("deliveryDays[0]", contains(2, 4))
        .body("active", contains(true))
        .body("collect { it.first }", contains(true));
  }

  // B-BR1
  @Test
  @TestSecurity(
      user = "branch-list",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-list")})
  void theBranchesAreListedAsTheyWereAddedClosedOnesTooAndNoneOfAnotherBusiness()
      throws SQLException {
    long main;
    long cebu;
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "branch-list");
      BranchFixtures.cebu(c, TestOwners.createBusiness(c, "branch-list-" + UUID.randomUUID()));
      main = BranchFixtures.first(c, tenant);
      cebu = BranchFixtures.cebu(c, tenant);
      BranchFixtures.close(c, cebu);
      TestSql.execute(c, "UPDATE branch SET name = 'Warehouse' WHERE id = ?", main);
    }
    BranchApi.list()
        .then()
        .statusCode(200)
        .body("id", contains((int) main, (int) cebu))
        .body("name", contains("Warehouse", "Cebu"))
        .body("cutoff", contains("16:00:00", "14:00:00"))
        .body("deliveryDays[1]", contains(6, 7))
        .body("active", contains(true, false))
        .body("collect { it.first }", contains(true, false));
  }
}
