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
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.api.ContractOperations.Operation;
import ph.com.ridgewell.county.domain.Access;

/**
 * Who may call what, over the whole contract: every operation is tried as each kind of caller, and
 * the answer is the one ADR 0022's table gives.
 */
@QuarkusTest
class StaffAccessApiTest {
  @Inject AgroalDataSource source;

  /** The operation with an empty body, or with everything it needs to be a valid request. */
  private static Response call(Operation operation, boolean valid) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(valid ? AccessTable.validBody(operation.key()) : "{}")
        .request(
            operation.verb().toUpperCase(),
            operation.urlWith("1") + (valid ? AccessTable.validQuery(operation.key()) : ""));
  }

  private static List<Operation> operationsAbove(Access level) {
    return ContractOperations.all().stream()
        .filter(o -> AccessTable.LEVELS.get(o.key()) != null)
        .filter(o -> AccessTable.LEVELS.get(o.key()).compareTo(level) > 0)
        .toList();
  }

  @Test
  void theWalkReachesEveryRowOfTheTable() {
    assertEquals(
        new java.util.TreeSet<>(AccessTable.LEVELS.keySet()),
        new java.util.TreeSet<>(ContractOperations.all().stream().map(Operation::key).toList()));
  }

  @Test
  @TestSecurity(
      user = "access-nobody",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-nobody")})
  void aSignedInCallerWithNoBusinessIsNotFoundOnEveryMemberAndOwnerOperation() {
    List<String> wrong = new ArrayList<>();
    var operations = operationsAbove(Access.SIGNED_IN);
    assertEquals(38, operations.size());
    for (Operation operation : operations)
      for (boolean valid : List.of(false, true)) {
        var response = call(operation, valid);
        String detail = response.statusCode() == 404 ? response.jsonPath().getString("detail") : "";
        if (response.statusCode() != 404 || !"Not found".equals(detail))
          wrong.add(
              operation.key() + (valid ? " valid" : " empty") + " -> " + response.statusCode());
      }
    assertEquals(List.of(), wrong);
  }

  @Test
  @TestSecurity(
      user = "access-nobody-signed-in",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-nobody-signed-in")})
  void theSignedInOperationsStillAnswerACallerWithNoBusiness() {
    given().basePath("").get("/api/me").then().statusCode(200).body("tenant", nullValue());
    given()
        .basePath("")
        .queryParam("cutoff", "16:00")
        .queryParam("deliveryDays", "1")
        .get("/api/settings/preview")
        .then()
        .statusCode(200);
    given()
        .basePath("")
        .contentType("application/json")
        .body(AccessTable.validBody("POST tenants"))
        .post("/api/tenants")
        .then()
        .statusCode(201);
  }

  @Test
  @TestSecurity(
      user = "access-owner",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "access-owner")})
  void theOwnerIsRefusedNothingForItsLevelAndSeesItsBusiness() throws Exception {
    try (var c = source.getConnection()) {
      TestOwners.createBusiness(c, "access-owner");
    }
    given().basePath("").get("/api/settings").then().statusCode(200);
    given().basePath("").get("/api/orders").then().statusCode(200);
    List<String> refused = new ArrayList<>();
    for (Operation operation : ContractOperations.all())
      for (boolean valid : List.of(false, true)) {
        int status = call(operation, valid).statusCode();
        if (status == 403 || status == 401) refused.add(operation.key() + " -> " + status);
      }
    assertEquals(List.of(), refused);
  }
}
