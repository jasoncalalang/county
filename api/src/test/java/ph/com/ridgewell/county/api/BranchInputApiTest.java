package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** A branch that is no id is refused where it is written (plan PI15, T16). */
@QuarkusTest
class BranchInputApiTest {
  @Inject AgroalDataSource source;

  private List<Object> stored(BranchWrites writes) throws SQLException {
    try (Connection c = source.getConnection()) {
      return writes.stored(c);
    }
  }

  // A-K2
  @Test
  @TestSecurity(
      user = "branch-input",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-input")})
  void aBranchThatIsNoIdIsRefusedOnItsFieldAndNotRepeated() throws SQLException {
    BranchWrites writes;
    try (Connection c = source.getConnection()) {
      writes = BranchWrites.make(c, "branch-input");
    }
    var before = stored(writes);
    Map<String, String> expected = new TreeMap<>();
    Map<String, String> answered = new TreeMap<>();
    for (var write : writes.all())
      for (String branch : List.of("0", "-1", "-7340034", "\"x\"", "\"Cebuana\"", "\"\"")) {
        var answer = write.send(branch);
        String body = answer.asString();
        Map<String, String> errors =
            answer.statusCode() == 422 ? JsonPath.from(body).getMap("errors") : Map.of();
        expected.put(write.name() + " " + branch, "422 [" + write.field() + "]");
        answered.put(
            write.name() + " " + branch,
            answer.statusCode()
                + " "
                + errors.keySet()
                + (body.contains("Cebuana") || body.contains("7340034") ? " repeated" : ""));
      }
    assertEquals(expected, answered);
    assertEquals(before, stored(writes));
  }

  private void isAtTheFirst(String subject, Function<BranchWrites.Write, Response> sent)
      throws SQLException {
    BranchWrites writes;
    long first;
    try (Connection c = source.getConnection()) {
      writes = BranchWrites.make(c, subject);
      first = BranchFixtures.first(c, writes.shop().tenant());
    }
    Map<String, Integer> refused = new TreeMap<>();
    for (var write : writes.all()) {
      int status = sent.apply(write).statusCode();
      if (status != 200 && status != 201) refused.put(write.name(), status);
    }
    assertEquals(Map.of(), refused);
    try (Connection c = source.getConnection()) {
      for (String table : List.of("stock_movement", "production_run", "purchase_order", "reseller"))
        assertEquals(
            List.of(Map.of("branch_id", first)),
            TestSql.rows(
                c, "SELECT DISTINCT branch_id FROM " + table + " WHERE tenant_id = ?",
                writes.shop().tenant()),
            table);
    }
  }

  // As the dashboard of the release before branches sends it, and this one's of a row without one.
  @Test
  @TestSecurity(
      user = "branch-left-out",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-left-out")})
  void aWriteThatLeavesTheBranchOutIsAtTheFirst() throws SQLException {
    isAtTheFirst("branch-left-out", BranchWrites.Write::sendWithoutBranch);
  }

  @Test
  @TestSecurity(
      user = "branch-null",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-null")})
  void aWriteWhoseBranchIsNullIsAtTheFirst() throws SQLException {
    isAtTheFirst("branch-null", write -> write.send("null"));
  }

  // B-V1
  @Test
  @TestSecurity(
      user = "branch-query",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-query")})
  void aBranchInTheAddressThatIsNoIdIsRefusedAndNotRepeated() throws SQLException {
    BranchWrites writes;
    List<String> before;
    try (Connection c = source.getConnection()) {
      writes = BranchWrites.make(c, "branch-query");
      before = calendars(c, writes);
    }
    Map<String, String> expected = new TreeMap<>();
    Map<String, String> answered = new TreeMap<>();
    for (var query : BranchQueries.all(writes.shop(), BranchCalendarApiTest.inAMonth()))
      for (String branch :
          List.of("0", "-1", "-7340034", "x", "Cebuana", "", "1.5", "99999999999999999999")) {
        var answer = query.send(branch);
        String body = answer.asString();
        Map<String, String> errors =
            answer.statusCode() == 422 ? JsonPath.from(body).getMap("errors") : Map.of();
        expected.put(query.name() + " " + branch, "422 {branchId=Choose a branch}");
        answered.put(
            query.name() + " " + branch,
            answer.statusCode()
                + " "
                + errors
                + (body.contains("Cebuana") || body.contains("7340034") ? " repeated" : ""));
      }
    assertEquals(expected, answered);
    try (Connection c = source.getConnection()) {
      assertEquals(before, calendars(c, writes));
    }
  }

  private static List<String> calendars(Connection c, BranchWrites writes) throws SQLException {
    return BranchCalendarApiTest.stored(c, writes.shop().tenant());
  }
}
