package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.api.ListFixtures.Reseller;

/**
 * GET /api/orders/counts: how many orders each status has, and what they come to, for one delivery
 * date or for all, and the earliest delivery date with an order still to do (plan PI4: C1 to C4).
 * The dashboard's status chips, summary line, navigation count and default date read it, because a
 * page of the list is not the whole list.
 */
@QuarkusTest
class OrderCountsApiTest {
  private static final LocalDate D0 = LocalDate.of(2026, 12, 3);
  private static final LocalDate D1 = LocalDate.of(2026, 12, 4);
  private static final LocalDate D2 = LocalDate.of(2026, 12, 5);
  private static final LocalDate D3 = LocalDate.of(2026, 12, 6);
  private static final List<String> STATUSES = List.of("placed", "confirmed", "delivered", "cancelled");

  @Inject AgroalDataSource source;

  private record Shop(long tenant, long product, Reseller rosa) {}

  private Shop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, subject);
      return new Shop(
          tenant,
          ListFixtures.product(c, tenant, "Hamonado"),
          ListFixtures.reseller(c, tenant, "Aling Rosa"));
    }
  }

  private long order(Shop s, long number, String status, LocalDate date, String total)
      throws SQLException {
    try (Connection c = source.getConnection()) {
      return ListFixtures.order(c, s.tenant(), s.rosa().id(), s.product(), number, status, date, total);
    }
  }

  /**
   * On D1: placed 100.50 and 200.25, confirmed 300.00, delivered 10.00, 20.00 and 30.10,
   * cancelled 999.99. On D2: placed 5.00 and confirmed 7.00. On D0: delivered 1.00, cancelled
   * 2.00.
   */
  private void sevenDaysOfOrders(Shop s) throws SQLException {
    order(s, 1, "placed", D1, "100.50");
    order(s, 2, "placed", D1, "200.25");
    order(s, 3, "confirmed", D1, "300.00");
    order(s, 4, "delivered", D1, "10.00");
    order(s, 5, "delivered", D1, "20.00");
    order(s, 6, "delivered", D1, "30.10");
    order(s, 7, "cancelled", D1, "999.99");
    order(s, 8, "placed", D2, "5.00");
    order(s, 9, "confirmed", D2, "7.00");
    order(s, 10, "delivered", D0, "1.00");
    order(s, 11, "cancelled", D0, "2.00");
  }

  private static Response counts(String query) {
    return given().basePath("").get("/api/orders/counts" + query);
  }

  private static void status(Response r, String status, int count, float total) {
    r.then().body(status + ".count", is(count)).body(status + ".total", is(total));
  }

  @Test
  @TestSecurity(
      user = "counts-date",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "counts-date")})
  void aDatesCountsAreEachStatusesCountAndTotalForThatDateOnly() throws SQLException {
    sevenDaysOfOrders(shop("counts-date"));
    Response r = counts("?date=" + D1);
    r.then().statusCode(200);
    status(r, "placed", 2, 300.75f);
    status(r, "confirmed", 1, 300.0f);
    status(r, "delivered", 3, 60.1f);
    status(r, "cancelled", 1, 999.99f);
    r.then().body("earliestOpenDeliveryDate", is(D1.toString()));
    // Nothing but the four statuses and the date.
    assertEquals(
        Set.of("placed", "confirmed", "delivered", "cancelled", "earliestOpenDeliveryDate"),
        r.then().extract().jsonPath().getMap("$").keySet());
    assertEquals(Set.of("count", "total"), r.then().extract().jsonPath().getMap("placed").keySet());

    Response second = counts("?date=" + D2);
    status(second, "placed", 1, 5.0f);
    status(second, "confirmed", 1, 7.0f);
    status(second, "delivered", 0, 0.0f);
    status(second, "cancelled", 0, 0.0f);
  }

  @Test
  @TestSecurity(
      user = "counts-empty-date",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "counts-empty-date")})
  void aDateWithNoOrdersIsAllZerosAndHasNoEarliestDateAndMoneyKeepsTwoDecimals()
      throws SQLException {
    sevenDaysOfOrders(shop("counts-empty-date"));
    Response r = counts("?date=" + D3);
    r.then().statusCode(200).body("earliestOpenDeliveryDate", nullValue());
    for (String status : STATUSES) status(r, status, 0, 0.0f);
    String body = r.then().extract().asString();
    assertTrue(body.contains("\"total\":0.00"), body);
  }

  @Test
  @TestSecurity(
      user = "counts-all",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "counts-all")})
  void withoutADateTheCountsCoverEveryDateAndTheEarliestOpenDateIsThatOfAnOpenOrder()
      throws SQLException {
    Shop s = shop("counts-all");
    sevenDaysOfOrders(s);
    Response r = counts("");
    r.then().statusCode(200);
    status(r, "placed", 3, 305.75f);
    status(r, "confirmed", 2, 307.0f);
    status(r, "delivered", 4, 61.1f);
    status(r, "cancelled", 2, 1001.99f);
    // D0 has orders, but none that is placed or confirmed.
    r.then().body("earliestOpenDeliveryDate", is(D1.toString()));
    counts("?date=" + D0)
        .then()
        .body("earliestOpenDeliveryDate", nullValue())
        .body("delivered.count", is(1))
        .body("cancelled.count", is(1));
  }

  @Test
  @TestSecurity(
      user = "counts-earliest",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "counts-earliest")})
  void theEarliestOpenDateIsNullWhenNothingIsPlacedOrConfirmed() throws SQLException {
    Shop s = shop("counts-earliest");
    counts("").then().statusCode(200).body("earliestOpenDeliveryDate", nullValue());
    order(s, 1, "delivered", D1, "10.00");
    order(s, 2, "cancelled", D0, "10.00");
    counts("").then().body("earliestOpenDeliveryDate", nullValue());
    order(s, 3, "confirmed", D3, "10.00");
    counts("").then().body("earliestOpenDeliveryDate", is(D3.toString()));
    order(s, 4, "placed", D2, "10.00");
    counts("").then().body("earliestOpenDeliveryDate", is(D2.toString()));
  }

  @Test
  @TestSecurity(
      user = "counts-unnarrowed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "counts-unnarrowed")})
  void theCountsAreNotNarrowedByASearchOrAStatusOrPagingParameters() throws SQLException {
    sevenDaysOfOrders(shop("counts-unnarrowed"));
    Response plain = counts("?date=" + D1);
    Response narrowed = counts("?date=" + D1 + "&q=nobody&status=cancelled&limit=1&after=x");
    narrowed.then().statusCode(200);
    assertEquals(plain.asString(), narrowed.asString());
  }

  @Test
  @TestSecurity(
      user = "counts-bad-date",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "counts-bad-date")})
  void anEmptyOrBadDateIsRefusedOnTheDateField() throws SQLException {
    shop("counts-bad-date");
    for (String date : new String[] {"", "tomorrow", "2026-02-30", "2026-12-4", "12/04/2026"})
      counts("?date=" + date)
          .then()
          .statusCode(422)
          .contentType("application/problem+json")
          .body("errors", hasKey("date"))
          .body("errors.date", is("Enter a date such as 2026-11-05"))
          .body("errors.size()", is(1));
  }

  /** What the list says about a date: orders and money by status, read page by page. */
  private static Map<String, BigDecimal[]> fromTheList(LocalDate date) {
    Map<String, BigDecimal[]> byStatus = new LinkedHashMap<>();
    for (String status : STATUSES) byStatus.put(status, new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
    String after = null;
    do {
      var request = given().basePath("").queryParam("date", date.toString()).queryParam("limit", 2);
      if (after != null) request = request.queryParam("after", after);
      JsonPath json = request.get("/api/orders").then().statusCode(200).extract().jsonPath();
      List<String> statuses = json.getList("items.status");
      List<Number> totals = json.getList("items.total");
      for (int i = 0; i < statuses.size(); i++) {
        BigDecimal[] sum = byStatus.get(statuses.get(i));
        sum[0] = sum[0].add(BigDecimal.ONE);
        sum[1] = sum[1].add(new BigDecimal(totals.get(i).toString()));
      }
      after = json.getString("nextCursor");
    } while (after != null);
    return byStatus;
  }

  private static void agree(LocalDate date) {
    JsonPath counts = counts("?date=" + date).then().statusCode(200).extract().jsonPath();
    List<String> told = new ArrayList<>();
    List<String> read = new ArrayList<>();
    fromTheList(date)
        .forEach(
            (status, sum) -> {
              read.add(status + " " + sum[0] + " " + sum[1].setScale(2));
              told.add(
                  status
                      + " "
                      + counts.getInt(status + ".count")
                      + " "
                      + new BigDecimal(counts.getString(status + ".total")).setScale(2));
            });
    assertEquals(read, told);
  }

  @Test
  @TestSecurity(
      user = "counts-actions",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "counts-actions")})
  void afterConfirmDeliverAndCancelTheCountsAndTotalsMoveWithTheOrderAndAgreeWithTheList()
      throws SQLException {
    Shop s = shop("counts-actions");
    long a = order(s, 1, "placed", D1, "100.50");
    long b = order(s, 2, "placed", D1, "200.25");
    long c = order(s, 3, "placed", D1, "300.00");
    long d = order(s, 4, "placed", D1, "40.00");
    order(s, 5, "placed", D2, "5.00");
    agree(D1);
    status(counts("?date=" + D1), "placed", 4, 640.75f);

    given().basePath("").post("/api/orders/" + a + "/confirm").then().statusCode(200);
    given().basePath("").post("/api/orders/" + b + "/confirm").then().statusCode(200);
    agree(D1);
    Response confirmed = counts("?date=" + D1);
    status(confirmed, "placed", 2, 340.0f);
    status(confirmed, "confirmed", 2, 300.75f);

    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"paid\":false}")
        .post("/api/orders/" + a + "/deliver")
        .then()
        .statusCode(200);
    given().basePath("").post("/api/orders/" + c + "/cancel").then().statusCode(200);
    given().basePath("").post("/api/orders/" + b + "/cancel").then().statusCode(200);
    agree(D1);
    Response now = counts("?date=" + D1);
    status(now, "placed", 1, 40.0f);
    status(now, "confirmed", 0, 0.0f);
    status(now, "delivered", 1, 100.5f);
    status(now, "cancelled", 2, 500.25f);
    now.then().body("earliestOpenDeliveryDate", is(D1.toString()));
    // Another date was not touched, and the last open order leaves the earliest date.
    status(counts("?date=" + D2), "placed", 1, 5.0f);
    given().basePath("").post("/api/orders/" + d + "/cancel").then().statusCode(200);
    counts("?date=" + D1).then().body("earliestOpenDeliveryDate", nullValue());
    counts("").then().body("earliestOpenDeliveryDate", is(D2.toString()));
  }

  // Plan PI15, C-O1
  @Test
  @TestSecurity(
      user = "counts-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "counts-branch")})
  void aBranchsCountsAreOfItsOwnOrdersAClosedOneToo() throws SQLException {
    Shop s = shop("counts-branch");
    order(s, 1, "placed", D1, "100.50");
    long first = order(s, 2, "placed", D2, "200.25");
    long second = order(s, 3, "confirmed", D3, "300.00");
    long third = order(s, 4, "delivered", D2, "10.00");
    long main;
    long cebu;
    try (Connection c = source.getConnection()) {
      main = BranchFixtures.first(c, s.tenant());
      cebu = BranchFixtures.cebu(c, s.tenant());
      for (long order : new long[] {first, second, third})
        BranchFixtures.at(c, "sales_order", order, cebu);
      BranchFixtures.close(c, cebu);
    }
    Response atCebu = counts("?branchId=" + cebu);
    status(atCebu, "placed", 1, 200.25f);
    status(atCebu, "confirmed", 1, 300.0f);
    status(atCebu, "delivered", 1, 10.0f);
    status(atCebu, "cancelled", 0, 0.0f);
    atCebu.then().body("earliestOpenDeliveryDate", is(D2.toString()));
    Response onDate = counts("?branchId=" + cebu + "&date=" + D3);
    status(onDate, "placed", 0, 0.0f);
    status(onDate, "confirmed", 1, 300.0f);
    Response atMain = counts("?branchId=" + main);
    status(atMain, "placed", 1, 100.5f);
    status(atMain, "confirmed", 0, 0.0f);
    atMain.then().body("earliestOpenDeliveryDate", is(D1.toString()));
    status(counts(""), "placed", 2, 300.75f);
  }
}
