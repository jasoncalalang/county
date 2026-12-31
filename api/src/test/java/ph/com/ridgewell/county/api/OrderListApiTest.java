package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static ph.com.ridgewell.county.api.CatalogFixtures.baseOf;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.api.ListFixtures.Reseller;

/**
 * The order list carries what a dashboard row shows: reseller name and a summary of lines. It
 * answers one page, {@code {items, nextCursor}}: placed orders first, then confirmed, delivered and
 * cancelled, the highest number first within a status, {@code limit} rows at a time (plan PI4: O1
 * to O4).
 */
@QuarkusTest
class OrderListApiTest {
  @Inject AgroalDataSource source;

  private static String place(String token, String lines) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body("{\"lines\":" + lines + ",\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}")
        .post("/api/order/" + token + "/orders")
        .then()
        .statusCode(201)
        .extract()
        .path("deliveryDate");
  }

  @Test
  @TestSecurity(
      user = "order-list",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "order-list")})
  void listShowsResellerNameAndLineSummaries() throws SQLException {
    long hamonado, tocino;
    String rosa = UUID.randomUUID().toString().replace("-", "").substring(0, 22);
    String ben = UUID.randomUUID().toString().replace("-", "").substring(0, 22);
    try (var c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "order-list");
      hamonado = CatalogFixtures.product(c, tenant, "Hamonado", "pack", "120");
      tocino = CatalogFixtures.product(c, tenant, "Tocino", "kg", "320");
      TestSql.execute(
          c,
          "INSERT INTO reseller(tenant_id,branch_id,name,mobile,token) VALUES (?,"
              + TestSql.firstBranch(tenant)
              + ",'Aling Rosa','+639171234567',?)",
          tenant,
          rosa);
      TestSql.execute(
          c,
          "INSERT INTO reseller(tenant_id,branch_id,name,mobile,token) VALUES (?,"
              + TestSql.firstBranch(tenant)
              + ",'Mang Ben','+639171234568',?)",
          tenant,
          ben);
    }
    String date =
        place(
            rosa,
            "[{"
                + baseOf(tocino)
                + ",\"quantity\":5},{"
                + baseOf(hamonado)
                + ",\"quantity\":10}]");
    place(ben, "[{" + baseOf(hamonado) + ",\"quantity\":20}]");

    given()
        .basePath("")
        .queryParam("date", date)
        .get("/api/orders")
        .then()
        .statusCode(200)
        .body("items.size()", is(2))
        .body("items[0].resellerName", is("Mang Ben"))
        .body("items[0].items.productName", contains("Hamonado"))
        .body("items[0].items.quantity", contains(20))
        .body("items[1].resellerName", is("Aling Rosa"))
        .body("items[1].items.productName", contains("Hamonado", "Tocino"))
        .body("items[1].items.unit", contains("pack", "kg"))
        .body("items[1].items.quantity", contains(10, 5));

    int id =
        given()
            .basePath("")
            .queryParam("date", date)
            .get("/api/orders")
            .then()
            .extract()
            .path("items[1].id");
    given()
        .basePath("")
        .get("/api/orders/" + id)
        .then()
        .statusCode(200)
        .body("resellerName", is("Aling Rosa"));
  }

  @Test
  @TestSecurity(
      user = "order-list-empty",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "order-list-empty")})
  void emptyListIsAnEmptyArray() throws SQLException {
    try (var c = source.getConnection()) {
      TestOwners.createBusiness(c, "order-list-empty");
    }
    given()
        .basePath("")
        .get("/api/orders")
        .then()
        .statusCode(200)
        .body("items", empty())
        .body("nextCursor", nullValue());
  }


  private static final LocalDate D1 = LocalDate.of(2026, 12, 4);
  private static final LocalDate D2 = LocalDate.of(2026, 12, 5);

  private record Shop(long tenant, long product, Reseller rosa, Reseller ben) {}

  private Shop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, subject);
      return new Shop(
          tenant,
          ListFixtures.product(c, tenant, "Hamonado"),
          ListFixtures.reseller(c, tenant, "Aling Rosa"),
          ListFixtures.reseller(c, tenant, "Mang Ben"));
    }
  }

  private void order(Shop s, long number, String status, LocalDate date) throws SQLException {
    try (Connection c = source.getConnection()) {
      Reseller who = number % 2 == 0 ? s.rosa() : s.ben();
      ListFixtures.order(c, s.tenant(), who.id(), s.product(), number, status, date);
    }
  }

  /**
   * Ten orders written in an order that is neither their number's nor their status's: placed 10,
   * 7, 5, 1; confirmed 6, 2; delivered 9, 3; cancelled 8, 4. Numbers 6 and 7 are for D2.
   */
  private void tenOrders(Shop s) throws SQLException {
    order(s, 4, "cancelled", D1);
    order(s, 10, "placed", D1);
    order(s, 1, "placed", D1);
    order(s, 7, "placed", D2);
    order(s, 9, "delivered", D1);
    order(s, 2, "confirmed", D1);
    order(s, 6, "confirmed", D2);
    order(s, 3, "delivered", D1);
    order(s, 8, "cancelled", D1);
    order(s, 5, "placed", D1);
  }

  private record Page(List<Integer> numbers, String next, JsonPath json) {
    static Page of(Response response) {
      JsonPath json = response.then().statusCode(200).extract().jsonPath();
      return new Page(json.getList("items.number"), json.getString("nextCursor"), json);
    }
  }

  private static Page page(String date, String status, int limit, String after) {
    var request = given().basePath("").queryParam("limit", limit);
    if (date != null) request = request.queryParam("date", date);
    if (status != null) request = request.queryParam("status", status);
    if (after != null) request = request.queryParam("after", after);
    return Page.of(request.get("/api/orders"));
  }

  /** Every page from the first, with the same date and status on every request. */
  private static List<Page> walk(String date, String status, int limit) {
    List<Page> pages = new ArrayList<>();
    String after = null;
    do {
      Page page = page(date, status, limit, after);
      pages.add(page);
      after = page.next();
    } while (after != null && pages.size() < 100);
    return pages;
  }

  @Test
  @TestSecurity(
      user = "order-page-shape",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "order-page-shape")})
  void theListIsAnObjectWithItemsAndACursorThatIsNullAtTheEndAndRowsKeepTheirShape()
      throws SQLException {
    Shop s = shop("order-page-shape");
    order(s, 1, "placed", D1);
    var json =
        given()
            .basePath("")
            .get("/api/orders")
            .then()
            .statusCode(200)
            .body("$", hasKey("items"))
            .body("$", hasKey("nextCursor"))
            .extract()
            .jsonPath();
    assertEquals(Set.of("items", "nextCursor"), json.getMap("$").keySet());
    assertNull(json.get("nextCursor"));
    assertEquals(
        Set.of(
            "id",
            "number",
            "branchId",
            "resellerId",
            "resellerName",
            "placedAt",
            "deliveryDate",
            "status",
            "total",
            "paid",
            "amountPaid",
            "amountDue",
            "paymentStatus",
            "note",
            "items"),
        json.getMap("items[0]").keySet());
    assertEquals("Mang Ben", json.getString("items[0].resellerName"));
    assertEquals(List.of("Line of order 1"), json.getList("items[0].items.productName"));
  }

  @Test
  @TestSecurity(
      user = "order-page-order",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "order-page-order")})
  void placedComeFirstThenConfirmedDeliveredCancelledAndTheHighestNumberFirstWithinAStatus()
      throws SQLException {
    Shop s = shop("order-page-order");
    tenOrders(s);
    given()
        .basePath("")
        .get("/api/orders")
        .then()
        .statusCode(200)
        .body("items.number", contains(10, 7, 5, 1, 6, 2, 9, 3, 8, 4))
        .body(
            "items.status",
            contains(
                "placed",
                "placed",
                "placed",
                "placed",
                "confirmed",
                "confirmed",
                "delivered",
                "delivered",
                "cancelled",
                "cancelled"));
    given()
        .basePath("")
        .queryParam("date", D1.toString())
        .get("/api/orders")
        .then()
        .statusCode(200)
        .body("items.number", contains(10, 5, 1, 2, 9, 3, 8, 4));
    given()
        .basePath("")
        .queryParam("date", D2.toString())
        .get("/api/orders")
        .then()
        .statusCode(200)
        .body("items.number", contains(7, 6));
  }

  @Test
  @TestSecurity(
      user = "order-page-walk",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "order-page-walk")})
  void aLimitWalkWithADateGivesEveryRowOnceInOrderAndTheSecondPageHasItsItems()
      throws SQLException {
    Shop s = shop("order-page-walk");
    tenOrders(s);
    var pages = walk(D1.toString(), null, 3);
    assertEquals(
        List.of(List.of(10, 5, 1), List.of(2, 9, 3), List.of(8, 4)),
        pages.stream().map(Page::numbers).toList());
    assertNotNull(pages.get(0).next());
    assertNotNull(pages.get(1).next());
    assertNull(pages.get(2).next());
    // The rows of the later pages have their lines, each its own.
    for (Page page : pages)
      for (int i = 0; i < page.numbers().size(); i++)
        assertEquals(
            List.of("Line of order " + page.numbers().get(i)),
            page.json().getList("items[" + i + "].items.productName"));
  }

  @Test
  @TestSecurity(
      user = "order-page-exact",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "order-page-exact")})
  void exactlyLimitRowsLeftGivesNoCursorAndAStatusIsKeptOnEveryRequest() throws SQLException {
    Shop s = shop("order-page-exact");
    tenOrders(s);
    var pages = walk(D1.toString(), null, 4);
    assertEquals(
        List.of(List.of(10, 5, 1, 2), List.of(9, 3, 8, 4)),
        pages.stream().map(Page::numbers).toList());
    assertNull(pages.get(1).next());

    var placed = walk(D1.toString(), "placed", 1);
    assertEquals(
        List.of(List.of(10), List.of(5), List.of(1)), placed.stream().map(Page::numbers).toList());
    assertNull(placed.get(2).next());

    // A status and no date walks every date.
    var confirmed = walk(null, "confirmed", 1);
    assertEquals(
        List.of(List.of(6), List.of(2)), confirmed.stream().map(Page::numbers).toList());
  }

  @Test
  @TestSecurity(
      user = "order-page-fifty",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "order-page-fifty")})
  void withoutALimitFiftyOrdersComeAndLimit200IsAccepted() throws SQLException {
    Shop s = shop("order-page-fifty");
    for (int number = 1; number <= 51; number++) order(s, number, "placed", D1);
    var first = Page.of(given().basePath("").get("/api/orders"));
    assertEquals(50, first.numbers().size());
    assertEquals(51, first.numbers().get(0));
    assertNotNull(first.next());
    var all = page(null, null, 200, null);
    assertEquals(51, all.numbers().size());
    assertNull(all.next());
  }

  @Test
  @TestSecurity(
      user = "order-page-between",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "order-page-between")})
  void anOrderPlacedBetweenTwoPagesRepeatsNoRowAndDropsNone() throws SQLException {
    Shop s = shop("order-page-between");
    tenOrders(s);
    // Page one is placed 10, 7, 5, 1 and confirmed 6.
    Page first = page(null, null, 5, null);
    assertEquals(List.of(10, 7, 5, 1, 6), first.numbers());

    given()
        .basePath("")
        .contentType("application/json")
        .body(
            "{\"lines\":[{"
                + baseOf(s.product())
                + ",\"quantity\":1}],\"idempotencyKey\":\""
                + UUID.randomUUID()
                + "\"}")
        .post("/api/order/" + s.rosa().token() + "/orders")
        .then()
        .statusCode(201)
        .body("number", is(11));

    List<Integer> rest = new ArrayList<>();
    String after = first.next();
    do {
      Page page = page(null, null, 5, after);
      rest.addAll(page.numbers());
      after = page.next();
    } while (after != null);
    // The new order sorts before the position the cursor holds, so it repeats nothing, and every
    // row after that position is read once, in order.
    assertEquals(List.of(2, 9, 3, 8, 4), rest);
  }

  @Test
  @TestSecurity(
      user = "order-page-status",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "order-page-status")})
  void aStatusChangeBetweenTwoPagesMayRepeatARowAndNeverSkipsOne() throws SQLException {
    Shop s = shop("order-page-status");
    tenOrders(s);
    // Page one is placed 10, 7, 5, 1 and confirmed 6; the cursor sits after confirmed 6.
    Page first = page(null, null, 5, null);
    assertEquals(List.of(10, 7, 5, 1, 6), first.numbers());

    // Order 5 is confirmed after page one was read. A status only moves a row later in the list, so
    // it now sorts after the cursor and comes again; order 2, after the cursor, is cancelled and
    // moves further on, and is read once.
    int five = first.json().getInt("items[2].id");
    given().basePath("").post("/api/orders/" + five + "/confirm").then().statusCode(200);
    int two = given().basePath("").queryParam("status", "confirmed").get("/api/orders").then().extract().path("items.find { it.number == 2 }.id");
    given().basePath("").post("/api/orders/" + two + "/cancel").then().statusCode(200);

    List<Integer> rest = new ArrayList<>();
    String after = first.next();
    do {
      Page page = page(null, null, 5, after);
      rest.addAll(page.numbers());
      after = page.next();
    } while (after != null);
    // Every row that was after the cursor is read once, in the new order; 5 repeats, none is skipped.
    assertEquals(List.of(5, 9, 3, 8, 4, 2), rest);
  }

  private static Page search(String q, String date, String status, int limit, String after) {
    var request = given().basePath("").queryParam("q", q).queryParam("limit", limit);
    if (date != null) request = request.queryParam("date", date);
    if (status != null) request = request.queryParam("status", status);
    if (after != null) request = request.queryParam("after", after);
    return Page.of(request.get("/api/orders"));
  }

  private static List<Integer> found(String q) {
    return search(q, null, null, 50, null).numbers();
  }

  /** Orders of resellers named so that a search has something to tell apart. */
  private void searchShop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, subject);
      long product = ListFixtures.product(c, tenant, "Hamonado");
      long rosa = ListFixtures.reseller(c, tenant, "Aling Rosa").id();
      long ben = ListFixtures.reseller(c, tenant, "Mang Ben").id();
      long pure = ListFixtures.reseller(c, tenant, "100% Pure").id();
      long underscore = ListFixtures.reseller(c, tenant, "Sari_Sari").id();
      long space = ListFixtures.reseller(c, tenant, "Sari Sari").id();
      long stall = ListFixtures.reseller(c, tenant, "Stall 4").id();
      ListFixtures.order(c, tenant, ben, product, 12, "placed", D1);
      ListFixtures.order(c, tenant, rosa, product, 112, "placed", D1);
      ListFixtures.order(c, tenant, rosa, product, 120, "confirmed", D2);
      ListFixtures.order(c, tenant, rosa, product, 3, "placed", D2);
      ListFixtures.order(c, tenant, ben, product, 4, "delivered", D1);
      ListFixtures.order(c, tenant, pure, product, 5, "placed", D1);
      ListFixtures.order(c, tenant, underscore, product, 6, "placed", D1);
      ListFixtures.order(c, tenant, space, product, 7, "placed", D1);
      ListFixtures.order(c, tenant, stall, product, 8, "placed", D1);
    }
  }

  @Test
  @TestSecurity(
      user = "order-search-name",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "order-search-name")})
  void aSearchFindsTheOrdersOfResellersWhoseNameHasTheTextIgnoringCase() throws SQLException {
    searchShop("order-search-name");
    assertEquals(List.of(112, 3, 120), found("rosa"));
    assertEquals(List.of(112, 3, 120), found("ROSA"));
    assertEquals(List.of(112, 3, 120), found("  g Ro "));
    assertEquals(List.of(), found("nobody"));
    // The search is one more filter: within the date and the status, and a walk over the
    // matches gives the matches only.
    assertEquals(List.of(112), search("rosa", D1.toString(), null, 50, null).numbers());
    assertEquals(List.of(3, 120), search("rosa", D2.toString(), null, 50, null).numbers());
    assertEquals(List.of(112, 3), search("rosa", null, "placed", 50, null).numbers());
    assertEquals(List.of(3), search("rosa", D2.toString(), "placed", 50, null).numbers());
    assertEquals(List.of(), search("rosa", D1.toString(), "confirmed", 50, null).numbers());
    Page first = search("rosa", null, null, 1, null);
    assertEquals(List.of(112), first.numbers());
    Page second = search("rosa", null, null, 1, first.next());
    assertEquals(List.of(3), second.numbers());
    Page third = search("rosa", null, null, 1, second.next());
    assertEquals(List.of(120), third.numbers());
    assertNull(third.next());
  }

  @Test
  @TestSecurity(
      user = "order-search-number",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "order-search-number")})
  void aSearchForANumberFindsThatOrderAndNotOthersThatHaveItsDigits() throws SQLException {
    searchShop("order-search-number");
    assertEquals(List.of(12), found("12"));
    assertEquals(List.of(12), found("#12"));
    assertEquals(List.of(), found("#13"));
    // A name with the digits is found too, besides the order of that number.
    assertEquals(List.of(8, 4), found("4"));
    // With the hash it is a number only: no name has "#4".
    assertEquals(List.of(4), found("#4"));
    // Digits that are no order's number only find the names that have them.
    assertEquals(List.of(5), found("1"));
    assertEquals(List.of(), search("12", D2.toString(), null, 50, null).numbers());
    assertEquals(List.of(), search("#12", null, "confirmed", 50, null).numbers());
    assertEquals(List.of(12), search("#12", D1.toString(), "placed", 50, null).numbers());
  }

  @Test
  @TestSecurity(
      user = "order-search-literal",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "order-search-literal")})
  void percentUnderscoreAndBackslashAreSearchedAsThemselvesAndInjectionFindsNothing()
      throws SQLException {
    searchShop("order-search-literal");
    assertEquals(List.of(5), found("%"));
    assertEquals(List.of(6), found("_"));
    assertEquals(List.of(6), found("sari_"));
    assertEquals(List.of(7), found("sari s"));
    assertEquals(List.of(), found("\\"));
    assertEquals(List.of(), found("' or '1'='1"));
    assertEquals(List.of(), found("'; drop table sales_order; --"));
    // The table is still there.
    assertEquals(9, page(null, null, 50, null).numbers().size());
  }

  // Plan PI15, C-O1
  @Test
  @TestSecurity(
      user = "order-list-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "order-list-branch")})
  void theListIsOfOneBranchWhenOneIsNamedAndEachOrderSaysWhereItIs() throws SQLException {
    LocalDate day = LocalDate.of(2026, 12, 4);
    long tenant;
    long main;
    long cebu;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "order-list-branch");
      main = BranchFixtures.first(c, tenant);
      cebu = BranchFixtures.cebu(c, tenant);
      long product = ListFixtures.product(c, tenant, "Hamonado");
      long rosa = ListFixtures.reseller(c, tenant, "Aling Rosa").id();
      for (int number = 1; number <= 6; number++) {
        long order =
            ListFixtures.order(
                c,
                tenant,
                rosa,
                product,
                number,
                number == 6 ? "confirmed" : "placed",
                number == 5 ? day.plusDays(1) : day,
                "10.00");
        if (number % 2 == 1) BranchFixtures.at(c, "sales_order", order, cebu);
      }
      BranchFixtures.close(c, cebu);
    }
    assertEquals(
        List.of("5 cebu", "4 main", "3 cebu", "2 main", "1 cebu", "6 main"),
        places(orders(""), main, cebu));
    assertEquals(
        List.of("5 cebu", "3 cebu", "1 cebu"), places(orders("?branchId=" + cebu), main, cebu));
    assertEquals(
        List.of("4 main", "2 main", "6 main"), places(orders("?branchId=" + main), main, cebu));
    // Beside the other filters, and from page to page.
    assertEquals(
        List.of("4 main", "2 main"),
        places(orders("?status=placed&branchId=" + main), main, cebu));
    assertEquals(
        List.of("3 cebu"),
        places(orders("?q=%233&date=" + day + "&branchId=" + cebu), main, cebu));
    assertEquals(List.of(), places(orders("?q=%233&branchId=" + main), main, cebu));
    Response first = orders("?limit=2&branchId=" + cebu);
    assertEquals(List.of("5 cebu", "3 cebu"), places(first, main, cebu));
    Response last = orders("?limit=2&branchId=" + cebu + "&after=" + first.path("nextCursor"));
    assertEquals(List.of("1 cebu"), places(last, main, cebu));
    assertNull(last.path("nextCursor"));
  }

  private static Response orders(String query) {
    return given().basePath("").urlEncodingEnabled(false).get("/api/orders" + query);
  }

  /** The orders of a page as {@code "number branch"}. */
  private static List<String> places(Response page, long main, long cebu) {
    JsonPath json = page.then().statusCode(200).extract().jsonPath();
    List<String> places = new ArrayList<>();
    for (int i = 0; i < json.getList("items").size(); i++) {
      Object at = json.get("items[" + i + "].branchId");
      String where =
          at instanceof Number id && id.longValue() == main
              ? "main"
              : at instanceof Number other && other.longValue() == cebu ? "cebu" : "" + at;
      places.add(json.get("items[" + i + "].number") + " " + where);
    }
    return places;
  }

  // Plan PI15, C-O1
  @Test
  @TestSecurity(
      user = "order-says-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "order-says-branch")})
  void whateverTheOwnerDoesToAnOrderIsAnsweredWithItsBranch() throws SQLException {
    long cebu;
    long placed;
    long other;
    try (Connection c = source.getConnection()) {
      var s = StockShop.make(c, "order-says-branch");
      cebu = BranchFixtures.cebu(c, s.tenant());
      placed = s.order(c, "placed", StockShop.line(s.smallPack(), "1"));
      other = s.order(c, "placed", StockShop.line(s.smallPack(), "1"));
      for (long order : new long[] {placed, other})
        BranchFixtures.at(c, "sales_order", order, cebu);
    }
    List<Object> branches = new ArrayList<>();
    branches.add(given().basePath("").get("/api/orders/" + placed).path("branchId"));
    for (String action : List.of("confirm", "deliver", "mark-paid"))
      branches.add(StockApi.onOrder(placed, action).then().statusCode(200).extract().path("branchId"));
    branches.add(StockApi.onOrder(other, "cancel").then().statusCode(200).extract().path("branchId"));
    assertEquals(java.util.Collections.nCopies(5, (Object) Math.toIntExact(cebu)), branches);
  }

  // Plan PI16, A-L3: what is paid is read for the page, not for each of its rows.
  @Test
  @TestSecurity(
      user = "order-page-money",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "order-page-money")})
  void aPageOfFiftyOrdersWithWhatIsPaidAsksNoMoreThanAPageOfOne() throws SQLException {
    Shop s = shop("order-page-money");
    for (int number = 1; number <= 50; number++) order(s, number, "delivered", D1);
    page(null, null, 1, null).json().getList("items");
    int ofOne =
        CountStatementHook.statementsOf(
            () -> assertEquals(1, page(null, null, 1, null).numbers().size()));
    int ofFifty =
        CountStatementHook.statementsOf(
            () ->
                assertEquals(
                    java.util.Collections.nCopies(50, 20.0f),
                    page(null, null, 50, null).json().getList("items.amountDue")));
    assertEquals(ofOne, ofFifty);
  }
}
