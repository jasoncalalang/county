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
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * GET /api/products answers one page, {@code {items, nextCursor}}: active products first, then by
 * id, {@code limit} rows at a time (plan PI4: P1 to P4).
 */
@QuarkusTest
class ProductListApiTest {
  @Inject AgroalDataSource source;

  private long shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestOwners.createBusiness(c, subject);
    }
  }

  private long product(long tenant, String name, boolean active) throws SQLException {
    try (Connection c = source.getConnection()) {
      return (Long)
          TestSql.one(
                  c,
                  "INSERT INTO product(tenant_id,name,unit,price,active) VALUES (?,?,'pack',10,?)"
                      + " RETURNING id",
                  tenant,
                  name,
                  active)
              .get("id");
    }
  }

  private List<Long> products(long tenant, int count, boolean active) throws SQLException {
    List<Long> ids = new ArrayList<>();
    for (int i = 0; i < count; i++) ids.add(product(tenant, "Product " + i, active));
    return ids;
  }

  private static Response page(String query) {
    return given().basePath("").get("/api/products" + query);
  }

  /** The ids of one page, and the cursor to go on with. */
  private record Page(List<Long> ids, String next) {
    static Page of(Response response) {
      JsonPath json = response.then().statusCode(200).extract().jsonPath();
      List<Long> ids = new ArrayList<>();
      for (Number id : json.<Number>getList("items.id")) ids.add(id.longValue());
      return new Page(ids, json.getString("nextCursor"));
    }
  }

  private static Page afterwards(int limit, String after) {
    var request = given().basePath("").queryParam("limit", limit);
    if (after != null) request = request.queryParam("after", after);
    return Page.of(request.get("/api/products"));
  }

  /** Every page from the first, {@code limit} rows each. */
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

  @Test
  @TestSecurity(
      user = "product-page-shape",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "product-page-shape")})
  void theListIsAnObjectWithItemsAndACursorThatIsNullAtTheEnd() throws SQLException {
    long tenant = shop("product-page-shape");
    page("")
        .then()
        .statusCode(200)
        .body("$", hasKey("items"))
        .body("$", hasKey("nextCursor"))
        .body("items", empty())
        .body("nextCursor", nullValue());

    List<Long> ids = products(tenant, 3, true);
    var json = page("").then().statusCode(200).extract().jsonPath();
    assertEquals(ids, Page.of(page("")).ids());
    assertEquals(Set.of("items", "nextCursor"), json.getMap("$").keySet());
    assertEquals(3, json.getList("items").size());
    assertNull(json.get("nextCursor"));
    // The row shape is the one the list had, with the unit's id, its fractions and the selling units.
    assertEquals(
        Set.of(
            "id", "name", "unit", "unitId", "fractional", "price", "active", "minOrderQuantity", "sellingUnits"),
        json.getMap("items[0]").keySet());
  }

  @Test
  @TestSecurity(
      user = "product-page-order",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "product-page-order")})
  void activeProductsComeBeforeInactiveOnesThenById() throws SQLException {
    long tenant = shop("product-page-order");
    long sleepy = product(tenant, "Longganisa", false);
    long ham = product(tenant, "Hamonado", true);
    long old = product(tenant, "Embutido", false);
    long tocino = product(tenant, "Tocino", true);
    assertEquals(List.of(ham, tocino, sleepy, old), Page.of(page("")).ids());
  }

  @Test
  @TestSecurity(
      user = "product-page-walk",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "product-page-walk")})
  void aLimitWalkGivesEveryRowOnceInOrderAndTheLastPageHasNoCursor() throws SQLException {
    long tenant = shop("product-page-walk");
    List<Long> expected = new ArrayList<>();
    expected.addAll(products(tenant, 3, true));
    expected.addAll(products(tenant, 2, false));

    var pages = walk(2);
    assertEquals(List.of(2, 2, 1), pages.stream().map(p -> p.ids().size()).toList());
    assertEquals(
        List.of(true, true, false), pages.stream().map(p -> p.next() != null).toList());
    assertEquals(expected, pages.stream().flatMap(p -> p.ids().stream()).toList());
  }

  @Test
  @TestSecurity(
      user = "product-page-exact",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "product-page-exact")})
  void exactlyLimitRowsLeftGivesNoCursor() throws SQLException {
    long tenant = shop("product-page-exact");
    products(tenant, 4, true);
    var pages = walk(2);
    assertEquals(List.of(2, 2), pages.stream().map(p -> p.ids().size()).toList());
    assertNull(pages.get(1).next());
    assertNull(afterwards(4, null).next());
    assertEquals(4, afterwards(4, null).ids().size());
  }

  @Test
  @TestSecurity(
      user = "product-page-default",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "product-page-default")})
  void withoutALimitFiftyRowsComeAndLimit200IsAccepted() throws SQLException {
    long tenant = shop("product-page-default");
    List<Long> ids = products(tenant, 51, true);
    var first = Page.of(page(""));
    assertEquals(ids.subList(0, 50), first.ids());
    assertEquals(true, first.next() != null);
    var rest = Page.of(page("?after=" + first.next()));
    assertEquals(ids.subList(50, 51), rest.ids());
    assertNull(rest.next());

    var all = Page.of(page("?limit=200"));
    assertEquals(ids, all.ids());
    assertNull(all.next());
  }

  @Test
  @TestSecurity(
      user = "product-page-insert",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "product-page-insert")})
  void aProductAddedBetweenTwoPagesRepeatsNoRowAndDropsNoneOfTheFirstFive() throws SQLException {
    long tenant = shop("product-page-insert");
    List<Long> five = products(tenant, 5, true);

    Page first = afterwards(2, null);
    assertEquals(five.subList(0, 2), first.ids());
    long added = product(tenant, "Added between the pages", true);
    Page second = afterwards(2, first.next());
    assertEquals(five.subList(2, 4), second.ids());
    Page third = afterwards(2, second.next());

    List<Long> seen = new ArrayList<>();
    seen.addAll(first.ids());
    seen.addAll(second.ids());
    seen.addAll(third.ids());
    assertEquals(seen.stream().distinct().toList(), seen, "no row twice");
    assertEquals(five, seen.subList(0, 5), "the first five, each once and in order");
    assertEquals(List.of(five.get(4), added), third.ids());
    assertNull(third.next());
  }

  /** The ids on every page of a search, {@code limit} rows each, following the cursor. */
  private static List<Long> found(String q, int limit) {
    List<Long> ids = new ArrayList<>();
    String after = null;
    for (int pages = 0; pages < 100; pages++) {
      var request = given().basePath("").queryParam("q", q).queryParam("limit", limit);
      if (after != null) request = request.queryParam("after", after);
      Page page = Page.of(request.get("/api/products"));
      ids.addAll(page.ids());
      after = page.next();
      if (after == null) return ids;
    }
    throw new AssertionError("the cursor never ended");
  }

  @Test
  @TestSecurity(
      user = "product-search",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "product-search")})
  void qFindsTheProductsWhoseNameHasThatTextWhateverTheCaseAndTheCursorWalksTheMatchesOnly()
      throws SQLException {
    long tenant = shop("product-search");
    long tocino = product(tenant, "Tocino", true);
    product(tenant, "Longganisa", true);
    long pork = product(tenant, "Pork TOCINO", true);
    product(tenant, "Hamonado", true);
    long old = product(tenant, "Old tocino", false);

    assertEquals(List.of(tocino, pork, old), Page.of(page("?q=toc")).ids());
    assertEquals(List.of(tocino, pork, old), Page.of(page("?q=TOCINO")).ids());
    // RestAssured encodes a query parameter itself: pass the text, not its encoding.
    assertEquals(List.of(tocino, pork, old), found("  toc ", 50));
    assertEquals(List.of(), found("longganisa ham", 50));

    var first = Page.of(page("?q=toc&limit=1"));
    assertEquals(List.of(tocino), first.ids());
    assertNotNull(first.next());
    assertEquals(List.of(tocino, pork, old), found("toc", 1));
    assertEquals(List.of(tocino, pork), found("toc", 2).subList(0, 2));
    assertNull(Page.of(page("?q=toc&limit=3")).next());
  }

  @Test
  @TestSecurity(
      user = "product-search-literal",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "product-search-literal")})
  void percentUnderscoreAndBackslashInQAreLiteralAndSqlInQIsOnlyText() throws SQLException {
    long tenant = shop("product-search-literal");
    long percent = product(tenant, "100% Pure", true);
    long underscore = product(tenant, "Snack_Pack", true);
    long backslash = product(tenant, "Back\\slash", true);
    long plain = product(tenant, "Tocino", true);

    assertEquals(List.of(percent), found("%", 50));
    assertEquals(List.of(underscore), found("_", 50));
    assertEquals(List.of(backslash), found("\\", 50));
    assertEquals(List.of(percent), found("0% P", 50));
    assertEquals(List.of(underscore), found("k_P", 50));
    assertEquals(List.of(), found("k__ack", 50));
    assertEquals(List.of(), found("\\%", 50));

    assertEquals(List.of(), found("' or '1'='1", 50));
    assertEquals(List.of(), found("'; drop table product; --", 50));
    // Nothing was dropped or widened.
    assertEquals(List.of(percent, underscore, backslash, plain), Page.of(page("")).ids());
  }
}
