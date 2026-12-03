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
      return TestSql.id(
          TestSql.one(
              c,
              "INSERT INTO reseller(tenant_id,name,mobile,token) VALUES (?,?,?,?) RETURNING id",
              tenant,
              name,
              String.format("+63917%07d", next),
              UUID.randomUUID().toString().replace("-", "").substring(0, 22)));
    }
  }

  private void order(long tenant, long reseller, long number, Instant placedAt)
      throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c,
          "INSERT INTO sales_order(tenant_id,reseller_id,number,placed_at,delivery_date,status,"
              + "total,idempotency_key) VALUES (?,?,?,?,current_date,'placed',10,?)",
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
    // The row shape is the one the list had.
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
            "priceTierId"),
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
}
