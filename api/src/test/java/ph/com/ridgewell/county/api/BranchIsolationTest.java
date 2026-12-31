package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A branch of one business named by the owner of another (plan PI15, T1). */
@QuarkusTest
class BranchIsolationTest {
  @Inject AgroalDataSource source;

  private List<List<Object>> stored(BranchWrites... shops) throws SQLException {
    try (Connection c = source.getConnection()) {
      return List.of(shops[0].stored(c), shops[1].stored(c));
    }
  }

  // B-I1
  @Test
  @TestSecurity(
      user = "branch-iso-add",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-iso-add")})
  void aBranchIsAddedToTheCallersBusinessWhateverTheBodyNames() throws SQLException {
    long own;
    long other;
    List<String> theirs;
    try (Connection c = source.getConnection()) {
      own = TestOwners.createBusiness(c, "branch-iso-add");
      other = TestOwners.createBusiness(c, "branch-iso-add-" + UUID.randomUUID());
      BranchFixtures.cebu(c, other);
      theirs = BranchFixtures.all(c, other);
    }
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Cebu\",\"tenantId\":" + other + "}")
        .post("/api/branches")
        .then()
        .statusCode(201);
    try (Connection c = source.getConnection()) {
      assertEquals(2, BranchFixtures.all(c, own).size());
      assertEquals(theirs, BranchFixtures.all(c, other));
    }
  }

  // B-I1
  @Test
  @TestSecurity(
      user = "branch-iso-own",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-iso-own")})
  void anotherBusinessesBranchIsNotFoundByAnyOperationAsAnUnknownOneIsNot() throws SQLException {
    long own;
    long other;
    long theirs;
    List<String> before;
    try (Connection c = source.getConnection()) {
      own = TestOwners.createBusiness(c, "branch-iso-own");
      other = TestOwners.createBusiness(c, "branch-iso-own-" + UUID.randomUUID());
      theirs = BranchFixtures.cebu(c, other);
      before = BranchFixtures.all(c, other);
    }
    for (long id : new long[] {theirs, Long.MAX_VALUE, 0})
      for (var answer :
          List.of(
              BranchApi.edit(id, BranchApi.edited("Mine", "15:00", "[1]")), BranchApi.close(id)))
        answer.then().statusCode(404).body("detail", is("Not found"));
    try (Connection c = source.getConnection()) {
      assertEquals(before, BranchFixtures.all(c, other));
      assertEquals(List.of(), AuditRows.entries(c, other));
      assertEquals(List.of(), AuditRows.entries(c, own));
    }
  }

  // B-I1 and B-I2
  @Test
  @TestSecurity(
      user = "branch-iso-move",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-iso-move")})
  void aResellerIsNotMovedToAnotherBusinessesBranchNorAnotherBusinessesReseller()
      throws SQLException {
    StockShop own;
    StockShop other;
    long mine;
    long theirs;
    List<Object> before;
    try (Connection c = source.getConnection()) {
      own = StockShop.make(c, "branch-iso-move");
      other = StockShop.make(c, "branch-iso-move-" + UUID.randomUUID());
      mine = BranchFixtures.cebu(c, own.tenant());
      theirs = BranchFixtures.cebu(c, other.tenant());
      before = resellers(c, own, other);
    }
    for (var answer :
        List.of(
            BranchApi.move(own.rosa(), theirs),
            BranchApi.move(own.rosa(), Long.MAX_VALUE),
            BranchApi.move(other.rosa(), mine),
            BranchApi.move(other.rosa(), theirs),
            BranchApi.move(Long.MAX_VALUE, mine)))
      answer.then().statusCode(404).body("detail", is("Not found"));
    try (Connection c = source.getConnection()) {
      assertEquals(before, resellers(c, own, other));
    }
  }

  private static List<Object> resellers(Connection c, StockShop... shops) throws SQLException {
    List<Object> rows = new ArrayList<>();
    for (var shop : shops) {
      rows.addAll(
          TestSql.rows(
              c,
              "SELECT r::text AS r FROM reseller r WHERE tenant_id = ? ORDER BY id",
              shop.tenant()));
      rows.addAll(AuditRows.entries(c, shop.tenant()));
    }
    return rows;
  }

  // A-I1
  @Test
  @TestSecurity(
      user = "branch-iso",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-iso")})
  void aBranchOfAnotherBusinessIsNotFoundAsAnUnknownOneIsNot() throws SQLException {
    BranchWrites a;
    BranchWrites b;
    long theirs;
    long own;
    try (Connection c = source.getConnection()) {
      a = BranchWrites.make(c, "branch-iso-a-" + UUID.randomUUID());
      b = BranchWrites.make(c, "branch-iso");
      theirs = BranchFixtures.first(c, a.shop().tenant());
      own = BranchFixtures.first(c, b.shop().tenant());
    }
    var before = stored(a, b);
    Map<String, String> expected = new TreeMap<>();
    Map<String, String> answered = new TreeMap<>();
    for (var write : b.all())
      for (long branch : new long[] {theirs, Long.MAX_VALUE}) {
        var answer = write.send(String.valueOf(branch));
        String which = write.name() + (branch == theirs ? ", theirs" : ", unknown");
        expected.put(which, "404 Not found");
        answered.put(which, answer.statusCode() + " " + answer.path("detail"));
      }
    assertEquals(expected, answered);
    assertEquals(before, stored(a, b));
    // Each is good but for the branch.
    for (var write : b.all())
      assertEquals(
          2, write.send(String.valueOf(own)).statusCode() / 100, write.name());
  }
}
