package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * Where a new reseller, an import of them, a run and a purchase order are, when the request says
 * and when it does not (plan PI15, B-RC1 and B-RC2).
 */
@QuarkusTest
class BranchCreatesApiTest {
  @Inject AgroalDataSource source;

  private BranchWrites shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return BranchWrites.make(c, subject);
    }
  }

  private long cebu(BranchWrites writes) throws SQLException {
    try (Connection c = source.getConnection()) {
      return BranchFixtures.cebu(c, writes.shop().tenant());
    }
  }

  private List<Object> stored(BranchWrites writes) throws SQLException {
    try (Connection c = source.getConnection()) {
      return writes.stored(c);
    }
  }

  /** The branch of the last row a write made. */
  private long madeAt(BranchWrites writes, BranchWrites.Write write) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.id(
          TestSql.one(
              c,
              "SELECT branch_id AS id FROM "
                  + BranchWrites.CREATES.get(write.name())
                  + " WHERE tenant_id = ? ORDER BY id DESC LIMIT 1",
              writes.shop().tenant()));
    }
  }

  private static String said(Response answer) {
    return switch (answer.statusCode()) {
      case 422 -> "422 " + answer.jsonPath().getMap("errors");
      case 409 -> "409 " + answer.path("detail");
      default -> "status " + answer.statusCode();
    };
  }

  private static Map<String, String> all(BranchWrites writes, String said) {
    Map<String, String> expected = new TreeMap<>();
    for (var write : writes.creates()) expected.put(write.name(), said);
    return expected;
  }

  private static Map<String, String> withoutBranch(BranchWrites writes) {
    Map<String, String> answered = new TreeMap<>();
    for (var write : writes.creates()) answered.put(write.name(), said(write.sendWithoutBranch()));
    return answered;
  }

  // B-RC1
  @Test
  @TestSecurity(
      user = "creates-two",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "creates-two")})
  void withTwoBranchesEachMustNameOneAndIsAtIt() throws SQLException {
    var writes = shop("creates-two");
    long cebu = cebu(writes);
    var before = stored(writes);
    assertEquals(all(writes, "422 {branchId=Choose a branch}"), withoutBranch(writes));
    assertEquals(before, stored(writes));
    Map<String, Long> at = new TreeMap<>();
    Map<String, Long> expected = new TreeMap<>();
    for (var write : writes.creates()) {
      assertEquals(201, write.send(String.valueOf(cebu)).statusCode(), write.name());
      expected.put(write.name(), cebu);
      at.put(write.name(), madeAt(writes, write));
    }
    assertEquals(expected, at);
  }

  // B-RC1
  @Test
  @TestSecurity(
      user = "creates-closed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "creates-closed")})
  void nothingNewIsPutAtAClosedBranch() throws SQLException {
    var writes = shop("creates-closed");
    long cebu = cebu(writes);
    try (Connection c = source.getConnection()) {
      BranchFixtures.close(c, cebu);
    }
    var before = stored(writes);
    var expected = all(writes, "422 {branchId=This branch is closed}");
    expected.put("made", "409 This branch is closed");
    Map<String, String> answered = new TreeMap<>();
    for (var write : writes.creates())
      answered.put(write.name(), said(write.send(String.valueOf(cebu))));
    assertEquals(expected, answered);
    assertEquals(before, stored(writes));
  }

  // B-RC2, as the dashboard of the release before sends them
  @Test
  @TestSecurity(
      user = "creates-one",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "creates-one")})
  void withOneBranchInAllTheyMayLeaveItOutAndWithAClosedOneTheyMayNot() throws SQLException {
    var writes = shop("creates-one");
    long main;
    try (Connection c = source.getConnection()) {
      main = BranchFixtures.first(c, writes.shop().tenant());
    }
    for (var write : writes.creates()) {
      assertEquals(201, write.sendWithoutBranch().statusCode(), write.name());
      assertEquals(main, madeAt(writes, write), write.name());
    }
    long cebu = cebu(writes);
    try (Connection c = source.getConnection()) {
      BranchFixtures.close(c, cebu);
    }
    // One that is null is one left out.
    for (var write : writes.creates())
      assertEquals("422 {branchId=Choose a branch}", said(write.send("null")), write.name());
    var before = stored(writes);
    assertEquals(all(writes, "422 {branchId=Choose a branch}"), withoutBranch(writes));
    assertEquals(before, stored(writes));
  }

  // B-RC1
  @Test
  @TestSecurity(
      user = "creates-reseller",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "creates-reseller")})
  void aResellerSaysWhichBranchTheyAreAt() throws SQLException {
    var writes = shop("creates-reseller");
    long cebu = cebu(writes);
    ClockFixtures.json()
        .body(
            StockApi.at(cebu, ImportFixtures.reseller("Lito", "+639171234569")))
        .post("/api/resellers")
        .then()
        .statusCode(201)
        .body("branchId", is((int) cebu));
    BranchApi.move(writes.shop().rosa(), cebu)
        .then()
        .statusCode(200)
        .body("branchId", is((int) cebu));
    long main = BranchApi.list().jsonPath().getLong("[0].id");
    given()
        .basePath("")
        .get("/api/resellers")
        .then()
        .statusCode(200)
        .body("items.collect { it.name + it.branchId }", is(List.of("Ben" + main, "Lito" + cebu, "Rosa" + cebu)));
  }
}
