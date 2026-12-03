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
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Quote scope comes from the owner's identity or the reseller's link, never from the body: another
 * tenant's quote, or a quote cut for another reseller of the same business, is not found.
 */
@QuarkusTest
class QuoteIsolationTest {
  @Inject AgroalDataSource source;

  record Tenant(long id, long product, long reseller, String token, long other, String otherToken) {}

  static String token() {
    return UUID.randomUUID().toString().replace("-", "").substring(0, 22);
  }

  /** A business with one product and two resellers. */
  static Tenant tenant(Connection c, String subject) throws SQLException {
    long tenant = TestOwners.createBusiness(c, subject);
    long product =
        ConcurrentOrderingTest.insert(
            c,
            "INSERT INTO product(tenant_id,name,unit,price) VALUES (?,'Hamonado','pack',120)"
                + " RETURNING id",
            tenant);
    String token = token();
    long reseller =
        ConcurrentOrderingTest.insert(
            c,
            "INSERT INTO reseller(tenant_id,name,mobile,token) VALUES (?,'Rosa','+639171234567',?)"
                + " RETURNING id",
            tenant,
            token);
    String otherToken = token();
    long other =
        ConcurrentOrderingTest.insert(
            c,
            "INSERT INTO reseller(tenant_id,name,mobile,token) VALUES (?,'Ben','+639171234568',?)"
                + " RETURNING id",
            tenant,
            otherToken);
    return new Tenant(tenant, product, reseller, token, other, otherToken);
  }

  /** A quote for 2 of the product at 120, already sent to the tenant's first reseller. */
  static long sentQuote(Connection c, Tenant t, long number) throws SQLException {
    long quote =
        ConcurrentOrderingTest.insert(
            c,
            "INSERT INTO quote(tenant_id,reseller_id,number,created_at,expires_on,delivery_date,"
                + "status,total,sent_at) VALUES (?,?,?,now(),?,?,'sent',240,now()) RETURNING id",
            t.id(),
            t.reseller(),
            number,
            LocalDate.now().plusDays(7),
            LocalDate.now().plusDays(1));
    ConcurrentOrderingTest.insert(
        c,
        "INSERT INTO quote_line(tenant_id,quote_id,product_id,product_name,unit,quantity,price,"
            + "total) VALUES (?,?,?,'Hamonado','pack',2,120,240) RETURNING id",
        t.id(),
        quote,
        t.product());
    return quote;
  }

  private static String accept() {
    return "{\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}";
  }

  @Test
  @TestSecurity(user = "quote-iso-b", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-iso-b")})
  void anotherTenantsQuotesAndResellersAreNotFound() throws SQLException {
    Tenant a;
    long quote;
    Tenant b;
    try (Connection c = source.getConnection()) {
      a = tenant(c, "quote-iso-a");
      quote = sentQuote(c, a, 1);
      b = tenant(c, "quote-iso-b");
    }
    given().basePath("").get("/api/quotes/" + quote).then().statusCode(404);
    given().basePath("").post("/api/quotes/" + quote + "/send").then().statusCode(404);
    given().basePath("").post("/api/quotes/" + quote + "/cancel").then().statusCode(404);
    given().basePath("").get("/api/quotes").then().statusCode(200).body("items", empty());
    given()
        .basePath("")
        .get("/api/quotes?resellerId=" + a.reseller())
        .then()
        .statusCode(200)
        .body("items", empty());
    // The body's reseller id is looked up in the owner's tenant only.
    given()
        .basePath("")
        .contentType("application/json")
        .body(
            "{\"resellerId\":"
                + a.reseller()
                + ",\"lines\":[{\"productId\":"
                + b.product()
                + ",\"quantity\":1}],\"expiresOn\":\""
                + LocalDate.now().plusDays(3)
                + "\"}")
        .post("/api/quotes")
        .then()
        .statusCode(404);
    // Nor can a product from another tenant be quoted.
    given()
        .basePath("")
        .contentType("application/json")
        .body(
            "{\"resellerId\":"
                + b.reseller()
                + ",\"lines\":[{\"productId\":"
                + a.product()
                + ",\"quantity\":1}],\"expiresOn\":\""
                + LocalDate.now().plusDays(3)
                + "\"}")
        .post("/api/quotes")
        .then()
        .statusCode(404);
    // Tenant B's link cannot reach tenant A's quote.
    given().basePath("").get("/api/order/" + b.token() + "/quotes/" + quote).then().statusCode(404);
    given()
        .basePath("")
        .contentType("application/json")
        .body(accept())
        .post("/api/order/" + b.token() + "/quotes/" + quote + "/accept")
        .then()
        .statusCode(404);
  }

  @Test
  void aQuoteForOneResellerIsNotFoundOnAnotherResellersLink() throws SQLException {
    Tenant t;
    long quote;
    try (Connection c = source.getConnection()) {
      t = tenant(c, "quote-iso-reseller");
      quote = sentQuote(c, t, 1);
    }
    String other = "/api/order/" + t.otherToken() + "/quotes";
    given().basePath("").get(other).then().statusCode(200).body("$", empty());
    given().basePath("").get(other + "/" + quote).then().statusCode(404);
    given()
        .basePath("")
        .contentType("application/json")
        .body(accept())
        .post(other + "/" + quote + "/accept")
        .then()
        .statusCode(404);
    given().basePath("").post(other + "/" + quote + "/decline").then().statusCode(404);
    // Still open for the reseller it was cut for.
    given()
        .basePath("")
        .get("/api/order/" + t.token() + "/quotes/" + quote)
        .then()
        .statusCode(200)
        .body("status", is("sent"));
  }

  @Test
  void unknownAndMalformedLinksAreNotFound() {
    given().basePath("").get("/api/order/" + token() + "/quotes").then().statusCode(404);
    given().basePath("").get("/api/order/short/quotes/1").then().statusCode(404);
  }

  /** What a cursor of the quote list is: its tag and a number, nothing else. */
  private static String quoteCursor(long number) {
    return java.util.Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(
            ("[\"q\"," + number + "]").getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }

  @Test
  @TestSecurity(user = "quote-iso-pages", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-iso-pages")})
  void aQuotePageAndAnyCursorStayInsideTheCallersOwnQuotes() throws SQLException {
    long mine;
    long theirs;
    long theirReseller;
    long myReseller;
    var week = LocalDate.now().plusDays(7);
    try (Connection c = source.getConnection()) {
      mine = TestOwners.createBusiness(c, "quote-iso-pages");
      theirs = TestOwners.createBusiness(c, "quote-pages-foreign-" + UUID.randomUUID());
      myReseller = ListFixtures.reseller(c, mine, "Rosa").id();
      theirReseller = ListFixtures.reseller(c, theirs, "Secret Rosa").id();
      // Numbers are a business's own, so the two use the same ones and others.
      ListFixtures.quote(c, mine, myReseller, 90, "draft", week);
      ListFixtures.quote(c, theirs, theirReseller, 52, "draft", week);
      ListFixtures.quote(c, theirs, theirReseller, 51, "draft", week);
      ListFixtures.quote(c, mine, myReseller, 70, "draft", week);
      ListFixtures.quote(c, theirs, theirReseller, 60, "draft", week);
      ListFixtures.quote(c, mine, myReseller, 20, "draft", week);
      ListFixtures.quote(c, mine, myReseller, 10, "draft", week);
      ListFixtures.quote(c, theirs, theirReseller, 5, "draft", week);
    }

    String all =
        given()
            .basePath("")
            .get("/api/quotes")
            .then()
            .statusCode(200)
            .body("items.number", contains(90, 70, 20, 10))
            .body("nextCursor", nullValue())
            .extract()
            .asString();
    org.junit.jupiter.api.Assertions.assertFalse(all.contains("Secret"));
    // The other tenant's reseller id selects nothing of theirs.
    given()
        .basePath("")
        .queryParam("resellerId", theirReseller)
        .get("/api/quotes")
        .then()
        .statusCode(200)
        .body("items", empty());

    // A cursor made from the other tenant's numbers is only a position among the caller's own.
    given()
        .basePath("")
        .queryParam("after", quoteCursor(51))
        .get("/api/quotes")
        .then()
        .statusCode(200)
        .body("items.number", contains(20, 10))
        .body("nextCursor", nullValue());
    given()
        .basePath("")
        .queryParam("after", quoteCursor(52))
        .queryParam("limit", 1)
        .get("/api/quotes")
        .then()
        .statusCode(200)
        .body("items.number", contains(20))
        .body("nextCursor", notNullValue());
    given()
        .basePath("")
        .queryParam("after", quoteCursor(Long.MAX_VALUE))
        .get("/api/quotes")
        .then()
        .statusCode(200)
        .body("items.number", contains(90, 70, 20, 10));
    given()
        .basePath("")
        .queryParam("after", quoteCursor(5))
        .get("/api/quotes")
        .then()
        .statusCode(200)
        .body("items", empty());
  }

  @Test
  void listingQuotesWithoutACredentialOrWithALinkTokenIsUnauthorizedWhateverIsAsked()
      throws SQLException {
    Tenant t;
    try (Connection c = source.getConnection()) {
      t = tenant(c, "quote-list-link-" + UUID.randomUUID());
    }
    for (String query : new String[] {"", "?limit=1", "?limit=abc&after=!!!", "?status=sent&q=1"}) {
      given().basePath("").get("/api/quotes" + query).then().statusCode(401);
      given()
          .basePath("")
          .header("Authorization", "Bearer " + t.token())
          .get("/api/quotes" + query)
          .then()
          .statusCode(401);
    }
  }

  @Test
  @TestSecurity(user = "quote-iso-search", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-iso-search")})
  void aQuoteSearchNeverFindsAnotherTenantsResellerNamesOrQuoteNumbers() throws SQLException {
    long own;
    var week = LocalDate.now().plusDays(7);
    try (Connection c = source.getConnection()) {
      long mine = TestOwners.createBusiness(c, "quote-iso-search");
      long theirs = TestOwners.createBusiness(c, "quote-search-foreign-" + UUID.randomUUID());
      long myShared = ListFixtures.reseller(c, mine, "Shared Rosa").id();
      long theirShared = ListFixtures.reseller(c, theirs, "Shared Rosa").id();
      long theirSecret = ListFixtures.reseller(c, theirs, "Secret Mila").id();
      own = ListFixtures.quote(c, mine, myShared, 5, "draft", week);
      ListFixtures.quote(c, theirs, theirShared, 5, "draft", week);
      ListFixtures.quote(c, theirs, theirSecret, 777, "draft", week);
      ListFixtures.quote(c, theirs, theirSecret, 778, "cancelled", week);
    }

    for (String q : new String[] {"secret", "mila", "777", "Q777", "#Q778"})
      given()
          .basePath("")
          .queryParam("q", q)
          .get("/api/quotes")
          .then()
          .statusCode(200)
          .body("items", empty())
          .body("nextCursor", nullValue());
    // A name and a number both businesses have find the caller's own quote once.
    for (String q : new String[] {"shared", "5", "Q5", "#Q5"})
      given()
          .basePath("")
          .queryParam("q", q)
          .get("/api/quotes")
          .then()
          .statusCode(200)
          .body("items.id", contains((int) own))
          .body("items.resellerName", contains("Shared Rosa"))
          .body("nextCursor", nullValue());
    given()
        .basePath("")
        .queryParam("q", "s")
        .queryParam("limit", 1)
        .get("/api/quotes")
        .then()
        .statusCode(200)
        .body("items.id", contains((int) own))
        .body("nextCursor", nullValue());
  }

  @Test
  @TestSecurity(user = "quote-iso-counts", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-iso-counts")})
  void anotherTenantsQuotesNeverCountInMyCounts() throws SQLException {
    var week = LocalDate.now().plusDays(7);
    long mine;
    try (Connection c = source.getConnection()) {
      mine = TestOwners.createBusiness(c, "quote-iso-counts");
      long theirs = TestOwners.createBusiness(c, "quote-counts-foreign-" + UUID.randomUUID());
      long theirReseller = ListFixtures.reseller(c, theirs, "Secret Rosa").id();
      ListFixtures.quote(c, theirs, theirReseller, 1, "draft", week);
      ListFixtures.quote(c, theirs, theirReseller, 2, "sent", week);
      ListFixtures.quote(c, theirs, theirReseller, 3, "sent", week.minusDays(30));
      ListFixtures.quote(c, theirs, theirReseller, 4, "cancelled", week);
    }
    var response = given().basePath("").get("/api/quotes/counts").then().statusCode(200);
    for (String status : new String[] {"draft", "sent", "accepted", "declined", "expired", "cancelled"})
      response.body(status, is(0));

    try (Connection c = source.getConnection()) {
      long reseller = ListFixtures.reseller(c, mine, "Rosa").id();
      ListFixtures.quote(c, mine, reseller, 1, "draft", week);
    }
    given()
        .basePath("")
        .get("/api/quotes/counts")
        .then()
        .statusCode(200)
        .body("draft", is(1))
        .body("sent", is(0))
        .body("expired", is(0))
        .body("cancelled", is(0));
  }

  @Test
  void countingQuotesWithoutACredentialOrWithALinkTokenIsUnauthorized() throws SQLException {
    Tenant t;
    try (Connection c = source.getConnection()) {
      t = tenant(c, "quote-counts-link-" + UUID.randomUUID());
    }
    given().basePath("").get("/api/quotes/counts").then().statusCode(401);
    given()
        .basePath("")
        .header("Authorization", "Bearer " + t.token())
        .get("/api/quotes/counts")
        .then()
        .statusCode(401);
  }
}
