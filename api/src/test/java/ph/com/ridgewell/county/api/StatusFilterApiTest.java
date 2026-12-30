package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.DiscrepancyFixtures.ham;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/**
 * The status filter of the order, quote and report lists: which values it takes, what it refuses,
 * and that it never reaches another business's rows. Statuses are lowercase on the wire, so all
 * three lists take exactly that text: no other case, and not an empty value. A request without the
 * parameter lists everything.
 */
@QuarkusTest
class StatusFilterApiTest {
  private static final String ORDER_STATUSES = "Use placed, confirmed, delivered or cancelled";
  private static final String QUOTE_STATUSES =
      "Use draft, sent, accepted, declined, expired or cancelled";
  private static final String REPORT_STATUSES = "Use open, approved or declined";
  private static final String PURCHASE_STATUSES = "Use draft, ordered, closed or cancelled";

  /**
   * Text that is not a status, including an empty value, padding and SQL, which must never reach a
   * query.
   */
  private static final String[] NOT_A_STATUS = {
    "", " ", "unknown", "open", "placed ", " placed", "placed' or '1'='1", "placed'; --", "%"
  };

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseTheClock() {
    clock.release();
  }

  private static Response list(String path, String status) {
    return given().basePath("").queryParam("status", status).get(path);
  }

  private static void refused(Response response, String message) {
    response
        .then()
        .statusCode(422)
        .contentType("application/problem+json")
        .body("errors", hasKey("status"))
        .body("errors.status", is(message));
  }

  private DiscrepancyFixtures.Shop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return DiscrepancyFixtures.shop(c, subject);
    }
  }

  @Test
  @TestSecurity(
      user = "filter-orders",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "filter-orders")})
  void theOrderListTakesEachStatusAndRefusesAnythingElseOnTheStatusField() throws SQLException {
    shop("filter-orders");
    for (String status : new String[] {"placed", "confirmed", "delivered", "cancelled"}) {
      list("/api/orders", status).then().statusCode(200);
    }
    given().basePath("").get("/api/orders").then().statusCode(200);
    for (String status : NOT_A_STATUS) refused(list("/api/orders", status), ORDER_STATUSES);
  }

  @Test
  @TestSecurity(
      user = "filter-quotes",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "filter-quotes")})
  void theQuoteListTakesEachStatusAndRefusesAnythingElseOnTheStatusField() throws SQLException {
    shop("filter-quotes");
    for (String status :
        new String[] {"draft", "sent", "accepted", "declined", "expired", "cancelled"}) {
      list("/api/quotes", status).then().statusCode(200);
    }
    given().basePath("").get("/api/quotes").then().statusCode(200);
    for (String status : NOT_A_STATUS) refused(list("/api/quotes", status), QUOTE_STATUSES);
  }

  @Test
  @TestSecurity(
      user = "filter-order-case",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "filter-order-case")})
  void theOrderListRefusesAnEmptyOrWronglyCasedStatus() throws SQLException {
    shop("filter-order-case");
    for (String status : new String[] {"", "PLACED", "Placed", "pLaCeD"})
      refused(list("/api/orders", status), ORDER_STATUSES);
  }

  @Test
  @TestSecurity(
      user = "filter-quote-case",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "filter-quote-case")})
  void theQuoteListRefusesAnEmptyOrWronglyCasedStatus() throws SQLException {
    shop("filter-quote-case");
    for (String status : new String[] {"", "SENT", "Expired", "eXpIrEd"})
      refused(list("/api/quotes", status), QUOTE_STATUSES);
  }

  @Test
  @TestSecurity(
      user = "filter-one-rule",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "filter-one-rule")})
  void allThreeListsReadTheStatusFilterByOneRule() throws SQLException {
    shop("filter-one-rule");
    String[][] lists = {
      {"/api/orders", ORDER_STATUSES, "placed"},
      {"/api/quotes", QUOTE_STATUSES, "sent"},
      {"/api/discrepancies", REPORT_STATUSES, "open"}
    };
    for (String[] row : lists) {
      String path = row[0];
      String exact = row[2];
      list(path, exact).then().statusCode(200);
      given().basePath("").get(path).then().statusCode(200);
      for (String status :
          new String[] {
            "", exact.toUpperCase(), exact.substring(0, 1).toUpperCase() + exact.substring(1)
          })
        refused(list(path, status), row[1]);
    }
  }

  @Test
  @TestSecurity(
      user = "filter-reports",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "filter-reports")})
  void theReportListRefusesPaddedAndInjectedStatusesOnTheStatusField() throws SQLException {
    shop("filter-reports");
    for (String status :
        new String[] {"open ", " open", "open' or '1'='1", "open'; --", "%", "placed"})
      refused(list("/api/discrepancies", status), REPORT_STATUSES);
  }

  /** An order of the shop's reseller in a status, delivering today. */
  private void orderIn(DiscrepancyFixtures.Shop s, String status) throws SQLException {
    try (Connection c = source.getConnection()) {
      DiscrepancyFixtures.order(c, s, s.rosa(), status, ham(s, "10"));
    }
  }

  /** A quote for the shop's reseller as stored, valid through {@code expiresOn}. */
  private void quoteIn(DiscrepancyFixtures.Shop s, long number, String status, LocalDate expiresOn)
      throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c,
          "INSERT INTO quote(tenant_id,reseller_id,number,created_at,expires_on,delivery_date,"
              + "status,total) VALUES (?,?,?,now(),?,current_date,?,1200)",
          s.tenant(),
          s.rosa(),
          number,
          expiresOn,
          status);
    }
  }

  @Test
  @TestSecurity(
      user = "filter-isolation",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "filter-isolation")})
  void aFilteredListNeverHoldsAnotherBusinessesOrdersOrQuotes() throws SQLException {
    var mine = shop("filter-isolation");
    var other = shop("filter-isolation-other");
    for (String status : new String[] {"placed", "confirmed", "delivered", "cancelled"}) {
      orderIn(other, status);
    }
    clock.pin(manila("2026-11-17T10:00:00"));
    LocalDate today = LocalDate.of(2026, 11, 17);
    quoteIn(other, 1, "draft", today.plusDays(7));
    quoteIn(other, 2, "sent", today.plusDays(7));
    quoteIn(other, 3, "sent", today.minusDays(3));
    quoteIn(other, 4, "cancelled", today.plusDays(7));
    quoteIn(other, 5, "declined", today.plusDays(7));
    orderIn(mine, "placed");
    quoteIn(mine, 1, "sent", today.plusDays(7));

    for (String status : new String[] {"confirmed", "delivered", "cancelled"})
      list("/api/orders", status).then().statusCode(200).body("items", empty());
    list("/api/orders", "placed").then().statusCode(200).body("items", hasSize(1));
    given().basePath("").get("/api/orders").then().body("items", hasSize(1));

    for (String status : new String[] {"draft", "expired", "cancelled", "declined", "accepted"})
      list("/api/quotes", status).then().statusCode(200).body("items", empty());
    list("/api/quotes", "sent").then().statusCode(200).body("items", hasSize(1));
    given().basePath("").get("/api/quotes").then().body("items", hasSize(1));
  }

  // Plan PI14, P10
  @Test
  @TestSecurity(
      user = "filter-purchases",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "filter-purchases")})
  void thePurchaseOrderListTakesEachStatusAndRefusesAnythingElseOnTheStatusField() throws SQLException {
    shop("filter-purchases");
    for (String status : new String[] {"draft", "ordered", "closed", "cancelled"})
      list("/api/purchase-orders", status).then().statusCode(200);
    given().basePath("").get("/api/purchase-orders").then().statusCode(200);
    for (String status : NOT_A_STATUS)
      refused(list("/api/purchase-orders", status), PURCHASE_STATUSES);
    for (String status : new String[] {"DRAFT", "Ordered"})
      refused(list("/api/purchase-orders", status), PURCHASE_STATUSES);
  }
}
