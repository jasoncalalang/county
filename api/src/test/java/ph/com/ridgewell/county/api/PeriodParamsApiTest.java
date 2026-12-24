package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.*;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Plan PI8, V1 and V2: the period every file and the statement take, checked on each of them. A
 * refusal is a 422 problem on the parameter's name that never repeats what was sent.
 */
@QuarkusTest
class PeriodParamsApiTest {
  @Inject AgroalDataSource source;

  private static final String ENTER = "Enter a date such as 2026-11-05";

  /** The operations that take a period, as addresses in the caller's own business. */
  private List<String> reports(String subject) throws SQLException {
    long reseller;
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, subject);
      reseller = ReportFixtures.reseller(c, tenant, "Rosa", "+639171234567");
    }
    return List.of(
        "/api/exports/orders",
        "/api/exports/sales-by-reseller",
        "/api/exports/sales-by-product",
        "/api/exports/sales-by-date",
        "/api/resellers/" + reseller + "/statement");
  }

  /** A request with the parameters given; a null value leaves the parameter out. */
  private static Response call(String path, String from, String to, String accept) {
    var request = given().basePath("").urlEncodingEnabled(true);
    if (accept != null) request.accept(accept);
    if (from != null) request.queryParam("from", from);
    if (to != null) request.queryParam("to", to);
    return request.get(path);
  }

  /** The values that are not exactly a date, by what they are; null means missing. */
  private static Map<String, String> notDates() {
    Map<String, String> values = new LinkedHashMap<>();
    values.put("missing", null);
    values.put("empty", "");
    values.put("a word", "tomorrow");
    values.put("month 13", "2026-13-01");
    values.put("short form", "2026-2-1");
    values.put("a signed year", "+12026-01-01");
    values.put("with a NUL", "2026-12-01\u0000");
    return values;
  }

  @Test
  @TestSecurity(
      user = "period-params-dates",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "period-params-dates")})
  void eachEndThatIsNotExactlyADateIsRefusedOnItsNameAsAProblem() throws SQLException {
    List<String> wrong = new ArrayList<>();
    for (String path : reports("period-params-dates")) {
      // What a rightful call asks for: a file, or the statement's JSON.
      String type = path.startsWith("/api/exports/") ? "text/csv" : "application/json";
      call(path, "2026-12-01", "2026-12-31", type).then().statusCode(200);
      for (var value : notDates().entrySet())
        for (String name : List.of("from", "to"))
          for (String accept : new String[] {null, type}) {
            String from = name.equals("from") ? value.getValue() : "2026-12-01";
            String to = name.equals("to") ? value.getValue() : "2026-12-31";
            var response = call(path, from, to, accept);
            String body = response.asString();
            boolean right =
                response.statusCode() == 422
                    && response.contentType().startsWith("application/problem+json")
                    && Map.of(name, ENTER).equals(response.jsonPath().getMap("errors"))
                    && (value.getValue() == null
                        || value.getValue().isEmpty()
                        || !body.contains(value.getValue().replace("\u0000", "")));
            if (!right)
                wrong.add(
                    path + " " + name + " " + value.getKey() + " accept " + accept + " -> "
                        + response.statusCode() + " " + body);
          }
    }
    assertEquals(List.of(), wrong);
  }

  @Test
  @TestSecurity(
      user = "period-params-both",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "period-params-both")})
  void bothEndsMissingAreRefusedTogether() throws SQLException {
    for (String path : reports("period-params-both")) {
      var response = call(path, null, null, null);
      assertEquals(422, response.statusCode(), path);
      assertEquals(
          Map.of("from", ENTER, "to", ENTER), response.jsonPath().getMap("errors"), path);
    }
  }

  @Test
  @TestSecurity(
      user = "period-params-range",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "period-params-range")})
  void anEndBeforeTheStartAndAPeriodOverThreeHundredSixtySixDaysAreRefusedOnTo()
      throws SQLException {
    List<String> wrong = new ArrayList<>();
    for (String path : reports("period-params-range")) {
      expect(wrong, path, call(path, "2026-12-02", "2026-12-01", null), 422,
          Map.of("to", "Use a date on or after the start date"));
      expect(wrong, path, call(path, "2026-12-01", "2026-12-01", null), 200, null);
      expect(wrong, path, call(path, "2026-01-01", "2027-01-01", null), 200, null);
      expect(wrong, path, call(path, "2026-01-01", "2027-01-02", null), 422,
          Map.of("to", "Use a period of at most 366 days"));
    }
    assertEquals(List.of(), wrong);
  }

  private static void expect(
      List<String> wrong, String path, Response response, int status, Map<String, String> errors) {
    boolean right =
        response.statusCode() == status
            && (errors == null || errors.equals(response.jsonPath().getMap("errors")));
    if (!right) wrong.add(path + " -> " + response.statusCode() + " " + response.asString());
  }
}
