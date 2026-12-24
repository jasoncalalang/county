package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.CatalogFixtures.baseOf;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/**
 * Quote validity and the times a quote records, at pinned instants. A quote is valid through the
 * whole of its last day in Manila and reads as expired from 00:00 the day after.
 */
@QuarkusTest
class QuoteClockApiTest {
  private static final String JSON = "application/json";

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private DiscrepancyFixtures.Shop shop(String subject) throws SQLException {
    try (var c = source.getConnection()) {
      return DiscrepancyFixtures.shop(c, subject);
    }
  }

  /** A sent quote for 10 packs, written as stored, valid through {@code expiresOn}. */
  private long sentQuote(DiscrepancyFixtures.Shop s, int number, String expiresOn)
      throws SQLException {
    try (var c = source.getConnection()) {
      return ClockFixtures.quote(c, s, number, "sent", expiresOn);
    }
  }

  private static Response accept(DiscrepancyFixtures.Shop s, long quote) {
    return given()
        .basePath("")
        .contentType(JSON)
        .body("{\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}")
        .post("/api/order/" + s.rosaToken() + "/quotes/" + quote + "/accept");
  }

  private static Response readAsReseller(DiscrepancyFixtures.Shop s, long quote) {
    return given().basePath("").get("/api/order/" + s.rosaToken() + "/quotes/" + quote);
  }

  private static Response post(String path) {
    return given().basePath("").post(path);
  }

  @Test
  void aQuoteCanBeAcceptedUntilTheLastSecondOfItsLastDayInManila() throws SQLException {
    var s = shop("quote-clock-last-day");
    long id = sentQuote(s, 1, "2026-11-17");
    clock.pin(manila("2026-11-17T23:59:59"));

    readAsReseller(s, id).then().statusCode(200).body("status", is("sent"));
    accept(s, id).then().statusCode(201);
  }

  @Test
  void aQuoteIsExpiredFromMidnightTheDayAfterItsLastDay() throws SQLException {
    var s = shop("quote-clock-day-after");
    long id = sentQuote(s, 1, "2027-01-15");
    clock.pin(manila("2027-01-16T00:00:00"));

    readAsReseller(s, id).then().statusCode(200).body("status", is("expired"));
    given()
        .basePath("")
        .get("/api/order/" + s.rosaToken() + "/quotes")
        .then()
        .statusCode(200)
        .body("$", empty());
    accept(s, id).then().statusCode(409).body("detail", is("Quote is now expired"));
  }

  private static Response ownerList(String status) {
    return given().basePath("").queryParam("status", status).get("/api/quotes");
  }

  private static Response openForReseller(DiscrepancyFixtures.Shop s) {
    return given().basePath("").get("/api/order/" + s.rosaToken() + "/quotes");
  }

  @Test
  @TestSecurity(
      user = "quote-clock-list-last-day",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-clock-list-last-day")})
  void onItsLastDayASentQuoteIsListedAsSentAndOpenAndNotAsExpired() throws SQLException {
    var s = shop("quote-clock-list-last-day");
    long id = sentQuote(s, 1, "2026-11-17");
    clock.pin(manila("2026-11-17T23:59:59"));

    ownerList("sent").then().statusCode(200).body("items.id", contains((int) id));
    ownerList("expired").then().statusCode(200).body("items", empty());
    openForReseller(s).then().statusCode(200).body("id", contains((int) id));
  }

  @Test
  @TestSecurity(
      user = "quote-clock-list-day-after",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-clock-list-day-after")})
  void theDayAfterItsLastDayASentQuoteIsListedAsExpiredAndNotAsSentOrOpen() throws SQLException {
    var s = shop("quote-clock-list-day-after");
    long id = sentQuote(s, 1, "2026-11-17");
    clock.pin(manila("2026-11-18T00:00:00"));

    ownerList("sent").then().statusCode(200).body("items", empty());
    ownerList("expired").then().statusCode(200).body("items.id", contains((int) id));
    ownerList("expired").then().body("items[0].status", is("expired"));
    openForReseller(s).then().statusCode(200).body("$", empty());
  }

  @Test
  @TestSecurity(
      user = "quote-clock-owner",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-clock-owner")})
  void createdSentAndCancelledTimesAreThePinnedInstants() throws SQLException {
    var s = shop("quote-clock-owner");
    Instant created = manila("2026-11-16T10:00:00");
    Instant sent = manila("2026-11-16T10:30:00.000001");
    Instant cancelled = manila("2026-11-17T08:15:00.5");

    clock.pin(created);
    var draft =
        given()
            .basePath("")
            .contentType(JSON)
            .body(
                "{\"resellerId\":"
                    + s.rosa()
                    + ",\"lines\":[{"
                    + baseOf(s.ham())
                    + ",\"quantity\":10}],\"expiresOn\":\"2027-01-15\"}")
            .post("/api/quotes")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();
    assertEquals(created.toString(), draft.getString("createdAt"));
    long id = draft.getLong("id");

    clock.pin(sent);
    assertEquals(sent.toString(), post("/api/quotes/" + id + "/send").jsonPath().getString("sentAt"));

    clock.pin(cancelled);
    var view = post("/api/quotes/" + id + "/cancel").jsonPath();
    assertEquals(cancelled.toString(), view.getString("cancelledAt"));
    assertEquals(created.toString(), view.getString("createdAt"));
    assertEquals(sent.toString(), view.getString("sentAt"));
  }

  @Test
  void aDeclineIsRecordedAtThePinnedInstant() throws SQLException {
    var s = shop("quote-clock-decline");
    long id = sentQuote(s, 1, "2027-01-15");
    Instant declined = manila("2026-11-16T14:00:00.250");
    clock.pin(declined);

    var view = post("/api/order/" + s.rosaToken() + "/quotes/" + id + "/decline").jsonPath();
    assertEquals(declined.toString(), view.getString("declinedAt"));
  }

  @Test
  void anAcceptanceRecordsOneInstantForTheQuoteAndTheOrderAndDatesDeliveryFromIt()
      throws SQLException {
    var s = shop("quote-clock-accept");
    long id = sentQuote(s, 1, "2027-01-15");
    Instant at = manila("2026-11-16T15:59:59.999999");
    clock.pin(at);

    var order = accept(s, id).then().statusCode(201).extract().jsonPath();
    assertEquals(at.toString(), order.getString("placedAt"));
    assertEquals("2026-11-17", order.getString("deliveryDate"));
    assertEquals(at.toString(), readAsReseller(s, id).jsonPath().getString("acceptedAt"));
  }
}
