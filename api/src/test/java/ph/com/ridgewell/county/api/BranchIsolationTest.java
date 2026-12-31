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

  // B-I2
  @Test
  @TestSecurity(
      user = "branch-iso-query",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-iso-query")})
  void aBranchOfAnotherBusinessInTheAddressIsNotFoundAsAnUnknownOneIsNot() throws SQLException {
    BranchWrites own;
    BranchWrites other;
    long theirs;
    long mine;
    try (Connection c = source.getConnection()) {
      other = BranchWrites.make(c, "branch-iso-query-" + UUID.randomUUID());
      own = BranchWrites.make(c, "branch-iso-query");
      theirs = BranchFixtures.cebu(c, other.shop().tenant());
      mine = BranchFixtures.cebu(c, own.shop().tenant());
    }
    var before = calendars(own, other);
    var queries = BranchQueries.all(own.shop(), BranchCalendarApiTest.inAMonth());
    Map<String, String> expected = new TreeMap<>();
    Map<String, String> answered = new TreeMap<>();
    for (var query : queries)
      for (long branch : new long[] {theirs, Long.MAX_VALUE}) {
        var answer = query.send(branch);
        String which = query.name() + (branch == theirs ? ", theirs" : ", unknown");
        expected.put(which, "404 Not found");
        answered.put(
            which,
            answer.statusCode() + (answer.statusCode() == 404 ? " " + answer.path("detail") : ""));
      }
    assertEquals(expected, answered);
    assertEquals(before, calendars(own, other));
    // Each is good but for the branch.
    for (var query : queries)
      assertEquals(2, query.send(mine).statusCode() / 100, query.name());
  }

  private List<String> calendars(BranchWrites... shops) throws SQLException {
    List<String> stored = new ArrayList<>();
    try (Connection c = source.getConnection()) {
      for (var each : shops)
        stored.addAll(BranchCalendarApiTest.stored(c, each.shop().tenant()));
    }
    return stored;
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
    long own;
    try (Connection c = source.getConnection()) {
      a = BranchWrites.make(c, "branch-iso-a-" + UUID.randomUUID());
      b = BranchWrites.make(c, "branch-iso");
      own = BranchFixtures.first(c, b.shop().tenant());
    }
    onlyItsOwn(a, b, own, b.all());
  }

  // C-I1
  @Test
  @TestSecurity(
      user = "branch-iso-ends",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-iso-ends")})
  void nothingGoesFromABranchOfAnotherBusinessNorToOne() throws SQLException {
    BranchWrites a;
    BranchWrites b;
    long own;
    long cebu;
    try (Connection c = source.getConnection()) {
      a = BranchWrites.make(c, "branch-iso-ends-a-" + UUID.randomUUID());
      b = BranchWrites.make(c, "branch-iso-ends");
      own = BranchFixtures.first(c, b.shop().tenant());
      cebu = BranchFixtures.cebu(c, b.shop().tenant());
      BranchFixtures.stock(c, cebu, b.shop().loose(), "7");
    }
    onlyItsOwn(a, b, own, b.ofTransfer(cebu));
  }

  /** Each write names the other business's branch and an unknown one, and then its own. */
  private void onlyItsOwn(
      BranchWrites a, BranchWrites b, long own, List<BranchWrites.Write> writes)
      throws SQLException {
    long theirs;
    try (Connection c = source.getConnection()) {
      theirs = BranchFixtures.first(c, a.shop().tenant());
    }
    var before = stored(a, b);
    Map<String, String> expected = new TreeMap<>();
    Map<String, String> answered = new TreeMap<>();
    for (var write : writes)
      for (long branch : new long[] {theirs, Long.MAX_VALUE}) {
        var answer = write.send(String.valueOf(branch));
        String which = write.name() + (branch == theirs ? ", theirs" : ", unknown");
        expected.put(which, "404 Not found");
        answered.put(which, answer.statusCode() + " " + answer.path("detail"));
      }
    assertEquals(expected, answered);
    assertEquals(before, stored(a, b));
    // Each is good but for the branch.
    for (var write : writes)
      assertEquals(
          2, write.send(String.valueOf(own)).statusCode() / 100, write.name());
  }

  // C-I1
  @Test
  @TestSecurity(
      user = "branch-iso-transfer",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-iso-transfer")})
  void anotherBusinessesGoodsAreNotTransferredWhoeversBranchesAreNamed() throws SQLException {
    StockShop own;
    StockShop other;
    long[] mine;
    long[] theirs;
    long myLot;
    long theirLot;
    List<Object> before;
    try (Connection c = source.getConnection()) {
      own = StockShop.make(c, "branch-iso-transfer");
      other = StockShop.make(c, "branch-iso-transfer-" + UUID.randomUUID());
      mine = ends(c, own);
      theirs = ends(c, other);
      myLot = lot(c, own, mine[0]);
      theirLot = lot(c, other, theirs[0]);
      before = transferred(c, own, other);
    }
    for (var answer :
        List.of(
            TransferApi.send(theirs[0], theirs[1], TransferApi.line(other.small(), "5")),
            TransferApi.send(mine[0], mine[1], TransferApi.line(other.small(), "5")),
            TransferApi.send(mine[0], mine[1], TransferApi.line(Long.MAX_VALUE, "5")),
            TransferApi.send(
                mine[0],
                mine[1],
                TransferApi.line(own.small(), "5"),
                TransferApi.line(other.small(), "500")),
            TransferApi.sendLots(theirs[0], theirs[1], TransferApi.lotLine(theirLot, "1")),
            TransferApi.sendLots(mine[0], mine[1], TransferApi.lotLine(theirLot, "1")),
            TransferApi.sendLots(mine[0], mine[1], TransferApi.lotLine(Long.MAX_VALUE, "1")),
            TransferApi.sendLots(
                mine[0],
                mine[1],
                TransferApi.lotLine(myLot, "1"),
                TransferApi.lotLine(theirLot, "500"))))
      answer.then().statusCode(404).body("detail", is("Not found"));
    try (Connection c = source.getConnection()) {
      assertEquals(before, transferred(c, own, other));
    }
  }

  /** Two branches of a shop with 12 of the small tocino at the first. */
  private static long[] ends(Connection c, StockShop shop) throws SQLException {
    long main = BranchFixtures.first(c, shop.tenant());
    BranchFixtures.stock(c, main, shop.small(), "12");
    return new long[] {main, BranchFixtures.cebu(c, shop.tenant())};
  }

  /** A lot of 3 of the small tocino at a branch. */
  private static long lot(Connection c, StockShop shop, long branch) throws SQLException {
    StockShop.lots(c, shop.tocino());
    return StockShop.lotAt(c, BranchFixtures.level(c, branch, shop.small()), "A1", null, "3");
  }

  private static List<Object> transferred(Connection c, StockShop... shops) throws SQLException {
    List<Object> rows = new ArrayList<>();
    for (var shop : shops) rows.addAll(TransferApi.stored(c, shop));
    return rows;
  }
}
