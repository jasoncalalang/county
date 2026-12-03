package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;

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
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/**
 * GET /api/quotes/counts: how many quotes each status has, with expiry read at the injected clock
 * as the list reads it (plan PI4: Q5). The dashboard's status chips read it, because a page of the
 * list is not the whole list. The clock is pinned to the morning of 17 November 2026 in Manila.
 */
@QuarkusTest
class QuoteCountsApiTest {
  private static final LocalDate TODAY = LocalDate.of(2026, 11, 17);
  private static final List<String> STATUSES =
      List.of("draft", "sent", "accepted", "declined", "expired", "cancelled");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private long tenant;
  private long reseller;
  private long product;
  private long number;

  private void shop(String subject) throws SQLException {
    clock.pin(manila("2026-11-17T10:00:00"));
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, subject);
      product = ListFixtures.product(c, tenant, "Hamonado");
      reseller = ListFixtures.reseller(c, tenant, "Aling Rosa").id();
      number = 0;
    }
  }

  private void quotes(int count, String status, int daysLeft) throws SQLException {
    try (Connection c = source.getConnection()) {
      for (int i = 0; i < count; i++) {
        Long accepted =
            status.equals("accepted")
                ? ListFixtures.order(c, tenant, reseller, product, 1000 + number, "placed", TODAY)
                : null;
        ListFixtures.quote(c, tenant, reseller, ++number, status, TODAY.plusDays(daysLeft), accepted);
      }
    }
  }

  private static Response counts() {
    return given().basePath("").get("/api/quotes/counts");
  }

  /** Two drafts; sent: two open (one on its last day) and three past their day; one stored as expired; and so on. */
  private void aMixOfQuotes() throws SQLException {
    quotes(2, "draft", 7);
    quotes(1, "sent", 3);
    quotes(1, "sent", 0);
    quotes(1, "sent", -1);
    quotes(2, "sent", -9);
    quotes(1, "expired", 13);
    quotes(3, "accepted", 7);
    quotes(1, "declined", 7);
    quotes(4, "cancelled", 7);
  }

  @Test
  @TestSecurity(
      user = "quote-counts-mix",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-counts-mix")})
  void eachStatusHasItsNumberAndASentQuotePastItsLastDayCountsAsExpired() throws SQLException {
    shop("quote-counts-mix");
    aMixOfQuotes();
    var json =
        counts()
            .then()
            .statusCode(200)
            .body("draft", is(2))
            .body("sent", is(2))
            .body("accepted", is(3))
            .body("declined", is(1))
            .body("expired", is(4))
            .body("cancelled", is(4))
            .extract()
            .jsonPath();
    // Nothing but a number for each of the six statuses.
    assertEquals(Set.copyOf(STATUSES), json.getMap("$").keySet());
  }

  @Test
  @TestSecurity(
      user = "quote-counts-clock",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-counts-clock")})
  void theNumbersMoveWithTheClockAtMidnightManila() throws SQLException {
    shop("quote-counts-clock");
    aMixOfQuotes();
    clock.pin(manila("2026-11-17T23:59:59"));
    counts().then().body("sent", is(2)).body("expired", is(4));
    // 00:00 on the 18th: the quote on its last day is expired.
    clock.pin(manila("2026-11-18T00:00:00"));
    counts().then().body("sent", is(1)).body("expired", is(5));
    clock.pin(manila("2026-11-21T00:00:00"));
    counts().then().body("sent", is(0)).body("expired", is(6)).body("draft", is(2));
  }

  @Test
  @TestSecurity(
      user = "quote-counts-list",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-counts-list")})
  void theCountsAgreeWithTheNumberOfQuotesTheListShowsForEachStatus() throws SQLException {
    shop("quote-counts-list");
    aMixOfQuotes();
    for (String when : new String[] {"2026-11-17T10:00:00", "2026-11-18T10:00:00"}) {
      clock.pin(manila(when));
      var counts = counts().then().statusCode(200).extract().jsonPath();
      int total = 0;
      for (String status : STATUSES) {
        int listed =
            given()
                .basePath("")
                .queryParam("status", status)
                .queryParam("limit", 200)
                .get("/api/quotes")
                .then()
                .statusCode(200)
                .extract()
                .jsonPath()
                .getList("items")
                .size();
        assertEquals(listed, counts.getInt(status), status + " at " + when);
        total += listed;
      }
      assertEquals(16, total);
    }
  }

  @Test
  @TestSecurity(
      user = "quote-counts-empty",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-counts-empty")})
  void aBusinessWithNoQuotesHasZeroForEveryStatusAndTheCountsIgnoreParameters()
      throws SQLException {
    shop("quote-counts-empty");
    var response = counts().then().statusCode(200);
    for (String status : STATUSES) response.body(status, is(0));
    quotes(1, "draft", 7);
    counts().then().body("draft", is(1));
    // A filter or a search does not narrow what the chips count.
    assertEquals(
        counts().asString(),
        given()
            .basePath("")
            .get("/api/quotes/counts?status=sent&q=nobody&resellerId=1&limit=1&after=x")
            .asString());
  }
}
