package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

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
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * GET /api/resellers answers one page, {@code {items, nextCursor}}: by name ignoring case, then by
 * id, {@code limit} rows at a time (plan PI4: R1 to R4).
 */
@QuarkusTest
class ResellerListApiTest {
  @Inject AgroalDataSource source;

  private long shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestOwners.createBusiness(c, subject);
    }
  }

  private long reseller(long tenant, String name) throws SQLException {
    try (Connection c = source.getConnection()) {
      long next =
          ((Number) TestSql.one(c, "SELECT count(*) + 1 AS n FROM reseller WHERE tenant_id=?", tenant).get("n"))
              .longValue();
      return reseller(tenant, name, String.format("+63917%07d", next));
    }
  }

  private long reseller(long tenant, String name, String mobile) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.id(
          TestSql.one(
              c,
              "INSERT INTO reseller(tenant_id,branch_id,name,mobile,token) VALUES (?,"
                  + TestSql.firstBranch(tenant)
                  + ",?,?,?) RETURNING id",
              tenant,
              name,
              mobile,
              UUID.randomUUID().toString().replace("-", "").substring(0, 22)));
    }
  }

  private String token(long id) throws SQLException {
    try (Connection c = source.getConnection()) {
      return (String) TestSql.one(c, "SELECT token FROM reseller WHERE id=?", id).get("token");
    }
  }

  private void order(long tenant, long reseller, long number, Instant placedAt)
      throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c,
          "INSERT INTO sales_order(tenant_id,branch_id,reseller_id,number,placed_at,"
              + "delivery_date,status,total,idempotency_key) VALUES (?,"
              + TestSql.firstBranch(tenant)
              + ",?,?,?,current_date,'placed',10,?)",
          tenant,
          reseller,
          number,
          java.sql.Timestamp.from(placedAt),
          UUID.randomUUID());
    }
  }

  /** The tenant's resellers in the order the list promises, as the database sorts them. */
  private List<Long> inOrder(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.rows(
              c, "SELECT id FROM reseller WHERE tenant_id=? ORDER BY lower(name), id", tenant)
          .stream()
          .map(row -> ((Number) row.get("id")).longValue())
          .toList();
    }
  }

  private record Page(List<Long> ids, String next, JsonPath json) {
    static Page of(Response response) {
      JsonPath json = response.then().statusCode(200).extract().jsonPath();
      List<Long> ids = new ArrayList<>();
      for (Number id : json.<Number>getList("items.id")) ids.add(id.longValue());
      return new Page(ids, json.getString("nextCursor"), json);
    }
  }

  private static Page page(String query) {
    return Page.of(given().basePath("").get("/api/resellers" + query));
  }

  private static Page afterwards(int limit, String after) {
    var request = given().basePath("").queryParam("limit", limit);
    if (after != null) request = request.queryParam("after", after);
    return Page.of(request.get("/api/resellers"));
  }

  private static List<Page> walk(int limit) {
    List<Page> pages = new ArrayList<>();
    String after = null;
    do {
      Page page = afterwards(limit, after);
      pages.add(page);
      after = page.next();
    } while (after != null && pages.size() < 100);
    return pages;
  }

  private static List<Long> ids(List<Page> pages) {
    return pages.stream().flatMap(p -> p.ids().stream()).toList();
  }

  @Test
  @TestSecurity(
      user = "reseller-page-shape",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "reseller-page-shape")})
  void theListIsAnObjectWithItemsAndACursorThatIsNullAtTheEnd() throws SQLException {
    long tenant = shop("reseller-page-shape");
    given()
        .basePath("")
        .get("/api/resellers")
        .then()
        .statusCode(200)
        .body("$", hasKey("nextCursor"))
        .body("items", empty())
        .body("nextCursor", nullValue());

    long a = reseller(tenant, "Aling Rosa");
    long b = reseller(tenant, "Bert");
    long c = reseller(tenant, "Cora");
    Page all = page("");
    assertEquals(List.of(a, b, c), all.ids());
    assertEquals(Set.of("items", "nextCursor"), all.json().getMap("$").keySet());
    assertNull(all.next());
    // The row shape is the one the list had, with the reseller's delivery days (plan PI7, R1).
    assertEquals(
        Set.of(
            "id",
            "name",
            "mobile",
            "status",
            "token",
            "orderLink",
            "linkExpiresAt",
            "lastOrderAt",
            "priceTierId",
            "deliveryDays",
            "branchId",
            "sms",
            "owed",
            "credit"),
        all.json().getMap("items[0]").keySet());
  }

  @Test
  @TestSecurity(
      user = "reseller-page-order",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "reseller-page-order")})
  void resellersComeByNameIgnoringAsciiCaseThenByIdForTheSameName() throws SQLException {
    long tenant = shop("reseller-page-order");
    long zeny = reseller(tenant, "Zeny");
    long bert = reseller(tenant, "bert");
    long rosa = reseller(tenant, "Aling Rosa");
    long rosaToo = reseller(tenant, "aling rosa");
    long mila = reseller(tenant, "Mila");
    long alsoMila = reseller(tenant, "MILA");
    assertEquals(List.of(rosa, rosaToo, bert, mila, alsoMila, zeny), page("").ids());
  }

  @Test
  @TestSecurity(
      user = "reseller-page-walk",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "reseller-page-walk")})
  void aLimitWalkGivesEveryRowOnceInOrderAndAnExactFitHasNoCursor() throws SQLException {
    long tenant = shop("reseller-page-walk");
    for (String name : List.of("Ana", "Bea", "Cris", "Dina", "Eva")) reseller(tenant, name);
    List<Long> expected = inOrder(tenant);

    var pages = walk(2);
    assertEquals(List.of(2, 2, 1), pages.stream().map(p -> p.ids().size()).toList());
    assertEquals(List.of(true, true, false), pages.stream().map(p -> p.next() != null).toList());
    assertEquals(expected, ids(pages));

    var exact = walk(5);
    assertEquals(1, exact.size());
    assertNull(exact.get(0).next());
    var half = walk(1);
    assertEquals(5, half.size());
    assertEquals(expected, ids(half));
  }

  @Test
  @TestSecurity(
      user = "reseller-page-default",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "reseller-page-default")})
  void withoutALimitFiftyRowsComeAndLimit200IsAccepted() throws SQLException {
    long tenant = shop("reseller-page-default");
    for (int i = 0; i < 51; i++) reseller(tenant, String.format("Reseller %02d", i));
    List<Long> expected = inOrder(tenant);
    var first = page("");
    assertEquals(expected.subList(0, 50), first.ids());
    assertNotNull(first.next());
    var rest = page("?after=" + first.next());
    assertEquals(expected.subList(50, 51), rest.ids());
    assertNull(rest.next());
    assertEquals(expected, page("?limit=200").ids());
  }

  @Test
  @TestSecurity(
      user = "reseller-page-insert",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "reseller-page-insert")})
  void aResellerAddedBetweenTwoPagesRepeatsNoRowAndDropsNoneOfTheFirstFive() throws SQLException {
    long tenant = shop("reseller-page-insert");
    for (String name : List.of("Ana", "Bea", "Cris", "Dina", "Eva")) reseller(tenant, name);
    List<Long> five = inOrder(tenant);

    Page first = afterwards(2, null);
    assertEquals(five.subList(0, 2), first.ids());
    // Sorts before everything already read: a row inserted behind the position is not shown.
    long behind = reseller(tenant, "Aaron");
    long ahead = reseller(tenant, "Zeny");
    Page second = afterwards(2, first.next());
    Page third = afterwards(2, second.next());
    List<Long> seen = new ArrayList<>();
    seen.addAll(first.ids());
    seen.addAll(second.ids());
    seen.addAll(third.ids());
    assertEquals(seen.stream().distinct().toList(), seen, "no row twice");
    assertEquals(five, seen.subList(0, 5), "the first five, each once and in order");
    assertEquals(List.of(five.get(4), ahead), third.ids());
    assertEquals(false, seen.contains(behind));
  }

  @Test
  @TestSecurity(
      user = "reseller-page-unicode",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "reseller-page-unicode")})
  void namesWithAccentedCapitalsOnAPageBoundaryAreEachReturnedOnce() throws SQLException {
    long tenant = shop("reseller-page-unicode");
    for (String name : List.of("Ana", "Ñandu", "ñame", "Zeny", "Émile", "émilie", "ÑANDU"))
      reseller(tenant, name);
    List<Long> expected = inOrder(tenant);
    // Every boundary: the last row of a page is each name in turn.
    for (int limit = 1; limit <= 4; limit++) {
      var pages = walk(limit);
      assertEquals(expected, ids(pages), "limit " + limit);
    }
  }

  @Test
  @TestSecurity(
      user = "reseller-page-dotted-capital-i",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "reseller-page-dotted-capital-i")})
  void namesWhoseLowerCaseDiffersInJavaAndInTheDatabaseAreEachReturnedOnce() throws SQLException {
    long tenant = shop("reseller-page-dotted-capital-i");
    // Capital I with a dot above: PostgreSQL's lower() gives "istanbul" where Java gives a longer
    // string, so a key lower-cased in Java would sort apart from the column and skip rows.
    for (String name : List.of("\u0130stanbul", "Istanbul", "istanbul", "Ana", "Zeny"))
      reseller(tenant, name);
    List<Long> expected = inOrder(tenant);
    for (int limit = 1; limit <= 4; limit++) {
      assertEquals(expected, ids(walk(limit)), "limit " + limit);
    }
  }

  @Test
  @TestSecurity(
      user = "reseller-page-last-order",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "reseller-page-last-order")})
  void lastOrderAtIsRightOnTheSecondPageAndNullForAResellerWhoHasNotOrdered()
      throws SQLException {
    long tenant = shop("reseller-page-last-order");
    long ana = reseller(tenant, "Ana");
    long bea = reseller(tenant, "Bea");
    long cris = reseller(tenant, "Cris");
    long dina = reseller(tenant, "Dina");
    long eva = reseller(tenant, "Eva");
    Instant early = Instant.parse("2026-11-20T01:00:00Z");
    Instant late = Instant.parse("2026-11-25T09:30:00Z");
    order(tenant, ana, 1, early);
    order(tenant, dina, 2, early);
    order(tenant, dina, 3, late);
    order(tenant, eva, 4, early);

    Page first = afterwards(3, null);
    assertEquals(List.of(ana, bea, cris), first.ids());
    assertEquals(early.toString(), first.json().getString("items[0].lastOrderAt"));
    assertNull(first.json().getString("items[1].lastOrderAt"));
    assertNull(first.json().getString("items[2].lastOrderAt"));

    Page second = afterwards(3, first.next());
    assertEquals(List.of(dina, eva), second.ids());
    assertEquals(late.toString(), second.json().getString("items[0].lastOrderAt"));
    assertEquals(early.toString(), second.json().getString("items[1].lastOrderAt"));
    assertNull(second.next());
  }

  /** The ids on every page of a search, {@code limit} rows each, following the cursor. */
  private static List<Long> found(String q, int limit) {
    List<Long> ids = new ArrayList<>();
    String after = null;
    for (int pages = 0; pages < 100; pages++) {
      var request = given().basePath("").queryParam("q", q).queryParam("limit", limit);
      if (after != null) request = request.queryParam("after", after);
      Page page = Page.of(request.get("/api/resellers"));
      ids.addAll(page.ids());
      after = page.next();
      if (after == null) return ids;
    }
    throw new AssertionError("the cursor never ended");
  }

  @Test
  @TestSecurity(
      user = "reseller-search",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "reseller-search")})
  void qFindsResellersByNameIgnoringCaseAndNeverByMobileNumberOrLinkToken() throws SQLException {
    long tenant = shop("reseller-search");
    long rosa = reseller(tenant, "Aling Rosa", "+639171234567");
    long bert = reseller(tenant, "Bert", "+639181111111");
    long rosario = reseller(tenant, "Rosario's Store", "+639192222222");
    long nandu = reseller(tenant, "Ñandu", "+639173333333");

    assertEquals(List.of(rosa, rosario), found("rosa", 50));
    assertEquals(List.of(rosa, rosario), found("ROSA", 50));
    assertEquals(List.of(rosa, rosario), found("  rOsA ", 50));
    assertEquals(List.of(rosa), found("aling r", 50));
    assertEquals(List.of(nandu), found("ñandu", 50));
    assertEquals(List.of(nandu), found("ÑANDU", 50));
    assertEquals(List.of(rosa, rosario), found("rosa", 1), "the cursor walks the matches only");
    assertEquals(List.of(bert), found("bert", 1));

    // A mobile number, in any spelling, and a token find nobody: mobile numbers are not searched.
    for (String mobile :
        new String[] {
          "09171234567", "+639171234567", "639171234567", "9171234567", "0917 123 4567", "917", "4567"
        }) assertEquals(List.of(), found(mobile, 50), mobile);
    assertEquals(List.of(), found(token(rosa), 50));
    assertEquals(List.of(), found(token(rosa).substring(0, 8), 50));
  }

  @Test
  @TestSecurity(
      user = "reseller-search-literal",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "reseller-search-literal")})
  void percentUnderscoreAndBackslashInQAreLiteralAndSqlInQIsOnlyText() throws SQLException {
    long tenant = shop("reseller-search-literal");
    long percent = reseller(tenant, "50% Off Store");
    long underscore = reseller(tenant, "Tita_Mila");
    long backslash = reseller(tenant, "Back\\door");
    long plain = reseller(tenant, "Aling Rosa");

    assertEquals(List.of(percent), found("%", 50));
    assertEquals(List.of(underscore), found("_", 50));
    assertEquals(List.of(backslash), found("\\", 50));
    assertEquals(List.of(percent), found("0% O", 50));
    assertEquals(List.of(underscore), found("a_M", 50));
    assertEquals(List.of(), found("a__M", 50));
    assertEquals(List.of(), found("\\%", 50));

    assertEquals(List.of(), found("' or '1'='1", 50));
    assertEquals(List.of(), found("'; drop table reseller; --", 50));
    assertEquals(inOrder(tenant), page("").ids());
    assertEquals(4, inOrder(tenant).size());
    assertEquals(List.of(plain), found("rosa", 50));
  }

  // Plan PI16, A-L3
  @Test
  @TestSecurity(
      user = "reseller-page-money",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "reseller-page-money")})
  void eachRowSaysWhatTheResellerOwesAndHasLeftOverAndOtherAnswersSayNothingOfIt()
      throws SQLException {
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, "reseller-page-money");
      long paid = PaymentFixtures.payment(c, s.tenant(), s.rosa().id(), "700", "2026-12-31");
      PaymentFixtures.line(
          c, s.tenant(), s.rosa().id(), paid, s.rosa().fiveHundred(), "450.25");
    }
    long ana = reseller(s.tenant(), "Ana");
    var rows = page("");
    assertEquals(List.of(ana, s.ben().id(), s.rosa().id()), rows.ids());
    assertEquals(List.of(0.0f, 1800.0f, 1349.75f), rows.json().getList("items.owed"));
    assertEquals(List.of(0.0f, 0.0f, 249.75f), rows.json().getList("items.credit"));
    given()
        .basePath("")
        .post("/api/resellers/" + s.rosa().id() + "/block")
        .then()
        .statusCode(200)
        .body("containsKey('owed')", is(true))
        .body("owed", nullValue())
        .body("containsKey('credit')", is(true))
        .body("credit", nullValue());
  }

  @Test
  @TestSecurity(
      user = "reseller-page-statements",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "reseller-page-statements")})
  void aPageOfFiftyResellersWithWhatTheyOweAsksNoMoreThanAPageOfOne() throws SQLException {
    long tenant = shop("reseller-page-statements");
    for (int i = 0; i < 50; i++) reseller(tenant, String.format("Reseller %02d", i));
    page("?limit=1");
    int ofOne =
        CountStatementHook.statementsOf(() -> assertEquals(1, page("?limit=1").ids().size()));
    int ofFifty =
        CountStatementHook.statementsOf(
            () ->
                assertEquals(
                    java.util.Collections.nCopies(50, 0.0f),
                    page("?limit=50").json().getList("items.owed")));
    assertEquals(ofOne, ofFifty);
  }
}
