package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hamcrest.Matchers.*;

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
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * What every list refuses in its paging parameters, with a 422 keyed by the parameter's name, as
 * every refused query parameter is (plan PI4: V1 to V3). The same refusals walk each list.
 */
@QuarkusTest
class PageParamsApiTest {
  private static final String LIMIT = "Use a number from 1 to 200";
  private static final String AFTER = "Use the nextCursor of the previous page";
  private static final String SEARCH = "Use 1 to 80 characters";

  @Inject AgroalDataSource source;

  /** A list, a cursor of another list, and keys of its own kind that were changed by hand. */
  private record Listing(String path, String otherListsCursor, List<String> forgedKeys) {}

  private static String b64(String text) {
    return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(UTF_8));
  }

  private static final Listing PRODUCTS =
      new Listing(
          "/api/products",
          b64("[\"r\",\"rosa\",1]"),
          List.of(
              b64("[\"p\",true,0]"),
              b64("[\"p\",true,\"1\"]"),
              b64("[\"p\",true,1,2]"),
              b64("[\"p\",\"true\",1]")));

  private static final Listing RESELLERS =
      new Listing(
          "/api/resellers",
          b64("[\"p\",true,1]"),
          List.of(
              b64("[\"r\",\"rosa\",0]"),
              b64("[\"r\",\"rosa\",\"1\"]"),
              b64("[\"r\",\"rosa\",1,2]"),
              b64("[\"r\",5,1]"),
              b64("[\"r\",\"ro\\u0000sa\",1]")));

  private static final Listing ORDERS =
      new Listing(
          "/api/orders",
          b64("[\"p\",true,1]"),
          List.of(
              b64("[\"o\",\"Placed\",1]"),
              b64("[\"o\",\"shipped\",1]"),
              b64("[\"o\",\"placed\",0]"),
              b64("[\"o\",\"placed\",\"1\"]"),
              b64("[\"o\",\"placed\",1,2]"),
              b64("[\"o\",1,1]"),
              b64("[\"o\",\"pla\\u0000ced\",1]")));

  private static final Listing QUOTES =
      new Listing(
          "/api/quotes",
          b64("[\"o\",\"placed\",1]"),
          List.of(
              b64("[\"q\",0]"),
              b64("[\"q\",-1]"),
              b64("[\"q\",\"1\"]"),
              b64("[\"q\",1,2]"),
              b64("[\"q\"]"),
              b64("[\"q\",null]")));

  private static final Listing AUDIT =
      new Listing(
          "/api/audit-log",
          b64("[\"q\",1]"),
          List.of(
              b64("[\"a\",0]"),
              b64("[\"a\",-1]"),
              b64("[\"a\",\"1\"]"),
              b64("[\"a\",1,2]"),
              b64("[\"a\"]"),
              b64("[\"a\",null]")));

  private static final Listing STOCK =
      new Listing(
          "/api/stock",
          b64("[\"p\",true,1]"),
          List.of(
              b64("[\"s\",0,1,1]"),
              b64("[\"s\",1,0,1]"),
              b64("[\"s\",1,1,0]"),
              b64("[\"s\",1]"),
              b64("[\"s\",1,2]"),
              b64("[\"s\",1,2,3,4]"),
              b64("[\"s\",\"1\",2,3]"),
              b64("[\"s\",1,2,null]")));

  /** Its cursor has the letter of the resellers' and one part less. */
  private static final Listing RUNS =
      new Listing(
          "/api/production-runs",
          b64("[\"r\",\"rosa\",1]"),
          List.of(
              b64("[\"r\",0]"),
              b64("[\"r\",-1]"),
              b64("[\"r\",\"1\"]"),
              b64("[\"r\",1,2]"),
              b64("[\"r\"]"),
              b64("[\"r\",null]")));

  private static final Listing TRANSFERS =
      new Listing(
          "/api/stock/transfers",
          b64("[\"r\",1]"),
          List.of(
              b64("[\"t\",0]"),
              b64("[\"t\",-1]"),
              b64("[\"t\",\"1\"]"),
              b64("[\"t\",1,2]"),
              b64("[\"t\"]"),
              b64("[\"t\",null]")));

  private static final Listing PURCHASE_ORDERS =
      new Listing(
          "/api/purchase-orders",
          b64("[\"p\",true,1]"),
          List.of(
              b64("[\"po\",0]"),
              b64("[\"po\",-1]"),
              b64("[\"po\",\"1\"]"),
              b64("[\"po\",1,2]"),
              b64("[\"po\"]"),
              b64("[\"po\",null]"),
              b64("[\"PO\",1]")));

  private static final Listing RECEIVING =
      new Listing(
          "/api/receiving",
          b64("[\"r\",\"2027-01-05\",1]"),
          List.of(
              b64("[\"rcv\",\"2027-01-05\",0]"),
              b64("[\"rcv\",\"2027-02-30\",1]"),
              b64("[\"rcv\",\"10000-01-01\",1]"),
              b64("[\"rcv\",20270105,1]"),
              b64("[\"rcv\",null,\"1\"]"),
              b64("[\"rcv\",null]"),
              b64("[\"rcv\",null,1,2]")));

  /** The lists that take a limit and a cursor. */
  private static final List<Listing> LISTS =
      List.of(
          PRODUCTS,
          RESELLERS,
          ORDERS,
          QUOTES,
          AUDIT,
          STOCK,
          RUNS,
          TRANSFERS,
          PURCHASE_ORDERS,
          RECEIVING);

  /** The lists that also take a search. */
  private static final List<Listing> SEARCHED = List.of(PRODUCTS, RESELLERS, ORDERS, QUOTES);

  private void shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      TestOwners.createBusiness(c, subject);
    }
  }

  private static Response get(Listing list, String name, String value) {
    return given().basePath("").queryParam(name, value).get(list.path());
  }

  private static void refused(Response response, String field, String message, String sent) {
    var body =
        response
            .then()
            .statusCode(422)
            .contentType("application/problem+json")
            .body("errors", hasKey(field))
            .body("errors." + field, is(message))
            .body("errors.size()", is(1))
            .extract()
            .asString();
    // What was sent is not echoed, unless it is too short to tell from the message.
    if (sent.length() > 3 && !message.contains(sent))
      org.junit.jupiter.api.Assertions.assertFalse(
          body.contains(sent), "the answer repeats what was sent: " + sent);
  }

  @Test
  @TestSecurity(
      user = "params-limit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "params-limit")})
  void aLimitOutsideOneToTwoHundredOrNotAWholeNumberIsRefusedOnTheLimitField()
      throws SQLException {
    shop("params-limit");
    for (Listing list : LISTS)
      for (String limit : new String[] {"0", "-1", "201", "abc", "1.5", "99999999999999999999", ""})
        refused(get(list, "limit", limit), "limit", LIMIT, limit);
  }

  @Test
  @TestSecurity(
      user = "params-limit-ok",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "params-limit-ok")})
  void theLimitsAtBothEndsOfTheRangeAreAccepted() throws SQLException {
    shop("params-limit-ok");
    for (Listing list : LISTS)
      for (String limit : new String[] {"1", "200"})
        get(list, "limit", limit).then().statusCode(200);
  }

  @Test
  @TestSecurity(
      user = "params-after",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "params-after")})
  void aCursorThatIsNotTheListsOwnIsRefusedOnTheAfterFieldAndNeverAFiveHundred()
      throws SQLException {
    shop("params-after");
    for (Listing list : LISTS) {
      List<String> bad = new ArrayList<>();
      bad.addAll(List.of("", "x", "!!!", b64("hello"), list.otherListsCursor(), "A".repeat(2000)));
      bad.addAll(list.forgedKeys());
      for (String after : bad) refused(get(list, "after", after), "after", AFTER, after);
    }
  }


  @Test
  @TestSecurity(
      user = "params-search",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "params-search")})
  void aSearchOfNoTextOrOverEightyCharactersOrWithANulIsRefusedOnTheQField()
      throws SQLException {
    shop("params-search");
    for (Listing list : SEARCHED)
      for (String q : new String[] {"", " ", "   \t ", "a".repeat(81), "ab\u0000cd", "\u0000"})
        refused(get(list, "q", q), "q", SEARCH, q);
  }

  @Test
  @TestSecurity(
      user = "params-search-ok",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "params-search-ok")})
  void aSearchOfEightyCharactersIsAcceptedAndPaddingDoesNotCount() throws SQLException {
    shop("params-search-ok");
    for (Listing list : SEARCHED)
      for (String q : new String[] {"a", "a".repeat(80), " " + "a".repeat(80) + " "})
        get(list, "q", q).then().statusCode(200);
  }

  // Plan PI12, Q3
  @Test
  @TestSecurity(
      user = "params-days",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "params-days")})
  void daysThatAreNotOneOfTheChoicesAreRefusedOnTheDaysField() throws SQLException {
    shop("params-days");
    for (String days : new String[] {"", "0", "31", "-7", "abcde", "30;DROP", "2147483655"})
      refused(
          given().basePath("").queryParam("days", days).get("/api/lots/expiring"),
          "days",
          "Use 7, 30, 60 or 90",
          days);
    given().basePath("").get("/api/lots/expiring").then().statusCode(200);
  }

  @Test
  void aBadLimitCursorOrSearchWithoutACredentialIsUnauthorizedNotRefused() {
    for (Listing list : LISTS) {
      get(list, "limit", "0").then().statusCode(401);
      get(list, "after", "!!!").then().statusCode(401);
      get(list, "q", "").then().statusCode(401);
    }
  }

  @Test
  @TestSecurity(
      user = "params-audit-q",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "params-audit-q")})
  void theAuditLogHasNoSearchAndIgnoresAQLikeAnyUnknownParameter() throws SQLException {
    shop("params-audit-q");
    for (String q : new String[] {"", "x", "\u0000", "a".repeat(81)})
      get(AUDIT, "q", q).then().statusCode(200);
  }

  // Plan PI16, A-L1: a list under one reseller, so its path is known once there is one.
  @Test
  @TestSecurity(
      user = "params-payments",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "params-payments")})
  void thePaymentsOfAResellerReadTheirLimitAndCursorLikeEveryList() throws SQLException {
    long reseller;
    try (Connection c = source.getConnection()) {
      reseller = PaymentShop.make(c, "params-payments").rosa().id();
    }
    var payments =
        new Listing(
            "/api/resellers/" + reseller + "/payments",
            b64("[\"t\",1]"),
            List.of(
                b64("[\"pay\",0]"),
                b64("[\"pay\",\"1\"]"),
                b64("[\"pay\",1,2]"),
                b64("[\"pay\"]"),
                b64("[\"pay\",null]")));
    for (String limit : new String[] {"1", "200"})
      get(payments, "limit", limit).then().statusCode(200);
    for (String limit : new String[] {"0", "201", "abc", ""})
      refused(get(payments, "limit", limit), "limit", LIMIT, limit);
    List<String> bad = new ArrayList<>(payments.forgedKeys());
    bad.addAll(List.of("", "x", "!!!", payments.otherListsCursor(), "A".repeat(2000)));
    for (String after : bad) refused(get(payments, "after", after), "after", AFTER, after);
  }
}
