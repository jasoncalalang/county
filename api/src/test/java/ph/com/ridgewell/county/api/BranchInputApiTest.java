package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.path.json.JsonPath;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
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

  // A-K2 and C-V1
  @Test
  @TestSecurity(
      user = "branch-input",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-input")})
  void aBranchThatIsNoIdIsRefusedOnItsFieldAndNotRepeated() throws SQLException {
    BranchWrites writes;
    List<BranchWrites.Write> all;
    try (Connection c = source.getConnection()) {
      writes = BranchWrites.make(c, "branch-input");
      all = new ArrayList<>(writes.all());
      all.addAll(writes.ofTransfer(BranchFixtures.cebu(c, writes.shop().tenant())));
    }
    var before = stored(writes);
    Map<String, String> expected = new TreeMap<>();
    Map<String, String> answered = new TreeMap<>();
    for (var write : all)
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
