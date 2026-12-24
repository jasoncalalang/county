package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.CatalogFixtures.baseOf;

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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.api.ListFixtures.Reseller;

/**
 * GET /api/quotes answers one page, {@code {items, nextCursor}}: the highest number first,
 * {@code limit} rows at a time, with the status filter reading expiry at the injected clock (plan
 * PI4: Q1 to Q3). The clock is pinned to the morning of 17 November 2026 in Manila.
 */
@QuarkusTest
class QuoteListApiTest {
  private static final LocalDate TODAY = LocalDate.of(2026, 11, 17);

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private record Shop(long tenant, long product, Reseller rosa, Reseller ben) {}

  private Shop shop(String subject) throws SQLException {
    clock.pin(manila("2026-11-17T10:00:00"));
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, subject);
      return new Shop(
          tenant,
          ListFixtures.product(c, tenant, "Hamonado"),
          ListFixtures.reseller(c, tenant, "Aling Rosa"),
          ListFixtures.reseller(c, tenant, "Mang Ben"));
    }
  }

  private void quote(Shop s, Reseller who, long number, String status, int daysLeft)
      throws SQLException {
    try (Connection c = source.getConnection()) {
      ListFixtures.quote(c, s.tenant(), who.id(), number, status, TODAY.plusDays(daysLeft));
    }
  }

  private record Page(List<Integer> numbers, List<String> statuses, String next, JsonPath json) {
    static Page of(Response response) {
      JsonPath json =
          response.then().statusCode(200).body("$", hasKey("items")).extract().jsonPath();
      return new Page(
          json.getList("items.number"),
          json.getList("items.status"),
          json.getString("nextCursor"),
          json);
    }
  }

  private static Page page(String status, Long reseller, int limit, String after) {
    var request = given().basePath("").queryParam("limit", limit);
    if (status != null) request = request.queryParam("status", status);
    if (reseller != null) request = request.queryParam("resellerId", reseller);
    if (after != null) request = request.queryParam("after", after);
    return Page.of(request.get("/api/quotes"));
  }

  /** Every page from the first, with the same filters on every request. */
  private static List<Page> walk(String status, Long reseller, int limit) {
    List<Page> pages = new ArrayList<>();
    String after = null;
    do {
      Page page = page(status, reseller, limit, after);
      pages.add(page);
      after = page.next();
    } while (after != null && pages.size() < 100);
    return pages;
  }

  private static List<List<Integer>> numbers(List<Page> pages) {
    return pages.stream().map(Page::numbers).toList();
  }

  @Test
  @TestSecurity(
      user = "quote-page-shape",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-page-shape")})
  void theListIsAnObjectWithItemsAndACursorThatIsNullAtTheEndAndRowsKeepTheirShape()
      throws SQLException {
    Shop s = shop("quote-page-shape");
    given()
        .basePath("")
        .get("/api/quotes")
        .then()
        .statusCode(200)
        .body("$", hasKey("items"))
        .body("$", hasKey("nextCursor"))
        .body("items", empty())
        .body("nextCursor", nullValue());
    quote(s, s.rosa(), 1, "draft", 7);
    var json = given().basePath("").get("/api/quotes").then().statusCode(200).extract().jsonPath();
    assertEquals(Set.of("items", "nextCursor"), json.getMap("$").keySet());
    assertNull(json.get("nextCursor"));
    assertEquals(
        Set.of(
            "id",
            "number",
            "resellerId",
            "resellerName",
            "createdAt",
            "deliveryDate",
            "expiresOn",
            "status",
            "total"),
        json.getMap("items[0]").keySet());
    assertEquals("Aling Rosa", json.getString("items[0].resellerName"));
  }

  @Test
  @TestSecurity(
      user = "quote-page-order",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-page-order")})
  void theHighestNumberComesFirstWhateverOrderTheRowsWereWritten() throws SQLException {
    Shop s = shop("quote-page-order");
    for (int number : new int[] {4, 7, 1, 6, 2, 5, 3})
      quote(s, number % 2 == 0 ? s.rosa() : s.ben(), number, "draft", 7);
    assertEquals(List.of(7, 6, 5, 4, 3, 2, 1), page(null, null, 50, null).numbers());
  }

  @Test
  @TestSecurity(
      user = "quote-page-walk",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-page-walk")})
  void aLimitWalkKeepsTheStatusAndTheResellerOnEveryRequestAndEndsWithNoCursor()
      throws SQLException {
    Shop s = shop("quote-page-walk");
    // Rosa has the even numbers, Ben the odd; drafts are 1 to 6, cancelled 7 to 10.
    for (int number = 1; number <= 10; number++)
      quote(s, number % 2 == 0 ? s.rosa() : s.ben(), number, number <= 6 ? "draft" : "cancelled", 7);

    var all = walk(null, null, 4);
    assertEquals(List.of(List.of(10, 9, 8, 7), List.of(6, 5, 4, 3), List.of(2, 1)), numbers(all));
    assertNotNull(all.get(0).next());
    assertNotNull(all.get(1).next());
    assertNull(all.get(2).next());

    var drafts = walk("draft", null, 2);
    assertEquals(List.of(List.of(6, 5), List.of(4, 3), List.of(2, 1)), numbers(drafts));
    // Exactly limit rows left: no cursor, not an empty page after it.
    assertNull(drafts.get(2).next());

    var rosa = walk(null, s.rosa().id(), 2);
    assertEquals(List.of(List.of(10, 8), List.of(6, 4), List.of(2)), numbers(rosa));
    var rosaCancelled = walk("cancelled", s.rosa().id(), 1);
    assertEquals(List.of(List.of(10), List.of(8)), numbers(rosaCancelled));
    assertNull(rosaCancelled.get(1).next());
  }

  @Test
  @TestSecurity(
      user = "quote-page-fifty",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-page-fifty")})
  void withoutALimitFiftyQuotesComeAndLimit200IsAccepted() throws SQLException {
    Shop s = shop("quote-page-fifty");
    for (int number = 1; number <= 51; number++) quote(s, s.rosa(), number, "draft", 7);
    var first = Page.of(given().basePath("").get("/api/quotes"));
    assertEquals(50, first.numbers().size());
    assertEquals(51, first.numbers().get(0));
    assertNotNull(first.next());
    var all = page(null, null, 200, null);
    assertEquals(51, all.numbers().size());
    assertNull(all.next());
  }

  @Test
  @TestSecurity(
      user = "quote-page-between",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-page-between")})
  void aQuoteCreatedBetweenTwoPagesRepeatsNoRowAndDropsNone() throws SQLException {
    Shop s = shop("quote-page-between");
    for (int number = 1; number <= 9; number++) quote(s, s.rosa(), number, "draft", 7);
    Page first = page(null, null, 3, null);
    assertEquals(List.of(9, 8, 7), first.numbers());

    given()
        .basePath("")
        .contentType("application/json")
        .body(
            "{\"resellerId\":"
                + s.rosa().id()
                + ",\"lines\":[{"
                + baseOf(s.product())
                + ",\"quantity\":1}],\"expiresOn\":\""
                + TODAY.plusDays(7)
                + "\"}")
        .post("/api/quotes")
        .then()
        .statusCode(201)
        .body("number", is(10));

    List<Integer> rest = new ArrayList<>();
    String after = first.next();
    do {
      Page page = page(null, null, 3, after);
      rest.addAll(page.numbers());
      after = page.next();
    } while (after != null);
    // The new quote sorts before the position the cursor holds: it repeats nothing, and every
    // quote after that position is read once.
    assertEquals(List.of(6, 5, 4, 3, 2, 1), rest);
  }

  @Test
  @TestSecurity(
      user = "quote-page-expiry",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-page-expiry")})
  void aSentQuotePastItsLastDayIsOnTheExpiredPagesAndNotOnTheSentOnes() throws SQLException {
    Shop s = shop("quote-page-expiry");
    quote(s, s.rosa(), 1, "sent", 3);
    quote(s, s.rosa(), 2, "sent", -7);
    quote(s, s.rosa(), 3, "expired", 13);
    quote(s, s.rosa(), 4, "sent", -1);
    quote(s, s.rosa(), 5, "sent", 0);
    quote(s, s.rosa(), 6, "draft", -2);

    var expired = walk("expired", null, 1);
    assertEquals(List.of(List.of(4), List.of(3), List.of(2)), numbers(expired));
    assertNull(expired.get(2).next());
    for (Page page : expired) assertEquals(List.of("expired"), page.statuses());

    var sent = walk("sent", null, 1);
    assertEquals(List.of(List.of(5), List.of(1)), numbers(sent));
    for (Page page : sent) assertEquals(List.of("sent"), page.statuses());

    // Without a status the rows read as they do on the day: 4 and 2 are expired, 5 still sent.
    var all = page(null, null, 50, null);
    assertEquals(List.of(6, 5, 4, 3, 2, 1), all.numbers());
    assertEquals(List.of("draft", "sent", "expired", "expired", "expired", "sent"), all.statuses());

    // The next day the last-day quote has expired too, and four days on so has quote 1.
    clock.pin(manila("2026-11-18T00:00:00"));
    assertEquals(List.of(5, 4, 3, 2), page("expired", null, 50, null).numbers());
    assertEquals(List.of(1), page("sent", null, 50, null).numbers());
    clock.pin(manila("2026-11-21T09:00:00"));
    assertEquals(List.of(), page("sent", null, 50, null).numbers());
    assertEquals(List.of(5, 4, 3, 2, 1), page("expired", null, 50, null).numbers());
  }

  private static Page search(String q, String status, Long reseller, int limit, String after) {
    var request = given().basePath("").queryParam("q", q).queryParam("limit", limit);
    if (status != null) request = request.queryParam("status", status);
    if (reseller != null) request = request.queryParam("resellerId", reseller);
    if (after != null) request = request.queryParam("after", after);
    return Page.of(request.get("/api/quotes"));
  }

  private static List<Integer> found(String q) {
    return search(q, null, null, 50, null).numbers();
  }

  /** Quotes of resellers named so that a search has something to tell apart. */
  private Shop searchShop(String subject) throws SQLException {
    Shop s = shop(subject);
    Reseller pure;
    Reseller underscore;
    Reseller space;
    Reseller stall;
    try (Connection c = source.getConnection()) {
      pure = ListFixtures.reseller(c, s.tenant(), "100% Pure");
      underscore = ListFixtures.reseller(c, s.tenant(), "Sari_Sari");
      space = ListFixtures.reseller(c, s.tenant(), "Sari Sari");
      stall = ListFixtures.reseller(c, s.tenant(), "Stall 7");
    }
    quote(s, s.ben(), 7, "draft", 7);
    quote(s, s.rosa(), 17, "draft", 7);
    quote(s, s.rosa(), 70, "sent", 7);
    quote(s, stall, 8, "draft", 7);
    quote(s, s.rosa(), 3, "cancelled", 7);
    quote(s, s.rosa(), 2, "sent", -3);
    quote(s, pure, 4, "draft", 7);
    quote(s, underscore, 5, "draft", 7);
    quote(s, space, 6, "draft", 7);
    return s;
  }

  @Test
  @TestSecurity(
      user = "quote-search-name",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-search-name")})
  void aSearchFindsTheQuotesOfResellersWhoseNameHasTheTextIgnoringCase() throws SQLException {
    Shop s = searchShop("quote-search-name");
    assertEquals(List.of(70, 17, 3, 2), found("rosa"));
    assertEquals(List.of(70, 17, 3, 2), found("ALING"));
    assertEquals(List.of(70, 17, 3, 2), found("  g Ro "));
    assertEquals(List.of(), found("nobody"));
    // One more filter beside the status, as read today, and the reseller.
    assertEquals(List.of(70), search("rosa", "sent", null, 50, null).numbers());
    assertEquals(List.of(2), search("rosa", "expired", null, 50, null).numbers());
    assertEquals(List.of(17), search("rosa", "draft", null, 50, null).numbers());
    assertEquals(List.of(), search("rosa", null, s.ben().id(), 50, null).numbers());
    assertEquals(List.of(70, 17, 3, 2), search("rosa", null, s.rosa().id(), 50, null).numbers());
    // A walk over the matches gives the matches only.
    var matches = new ArrayList<Page>();
    String after = null;
    do {
      Page page = search("rosa", null, null, 1, after);
      matches.add(page);
      after = page.next();
    } while (after != null && matches.size() < 10);
    assertEquals(List.of(List.of(70), List.of(17), List.of(3), List.of(2)), numbers(matches));
    assertNull(matches.get(3).next());
  }

  @Test
  @TestSecurity(
      user = "quote-search-number",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-search-number")})
  void aSearchForANumberFindsThatQuoteAndNotOthersThatHaveItsDigits() throws SQLException {
    searchShop("quote-search-number");
    for (String text : new String[] {"Q7", "q7", "#Q7", "#q7"})
      assertEquals(List.of(7), found(text), text);
    // Plain digits are the number, and the names that have them: Stall 7 is quote 8's reseller.
    assertEquals(List.of(8, 7), found("7"));
    // 17 and 70 are not 7, and 7 is not 17 or 70.
    assertEquals(List.of(17), found("Q17"));
    assertEquals(List.of(70), found("#Q70"));
    assertEquals(List.of(), found("Q1"));
    // The hash alone is not a quote number's spelling here, and no name has it.
    assertEquals(List.of(), found("#7"));
    assertEquals(List.of(), found("Q0"));
    assertEquals(List.of(7), search("Q7", "draft", null, 50, null).numbers());
    assertEquals(List.of(), search("Q7", "sent", null, 50, null).numbers());
  }

  @Test
  @TestSecurity(
      user = "quote-search-literal",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-search-literal")})
  void percentUnderscoreAndBackslashAreSearchedAsThemselvesAndInjectionFindsNothing()
      throws SQLException {
    searchShop("quote-search-literal");
    assertEquals(List.of(4), found("%"));
    assertEquals(List.of(5), found("_"));
    assertEquals(List.of(5), found("sari_"));
    assertEquals(List.of(6), found("sari s"));
    assertEquals(List.of(), found("\\"));
    assertEquals(List.of(), found("' or '1'='1"));
    assertEquals(List.of(), found("'; drop table quote; --"));
    assertEquals(9, page(null, null, 50, null).numbers().size());
  }
}
