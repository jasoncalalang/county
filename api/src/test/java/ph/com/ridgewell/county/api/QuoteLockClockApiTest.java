package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;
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
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/**
 * A request that waits for a row lock acts at the time the lock was granted, not at the time it
 * arrived: the rule it checks and the time it records are read after its last lock. Each test
 * holds the lock the method needs, starts the request at one pinned time, moves the clock while
 * the request waits, then releases the lock.
 */
@QuarkusTest
class QuoteLockClockApiTest {
  private static final String JSON = "application/json";
  private static final String BUSINESS = "SELECT id FROM business WHERE id = ? FOR UPDATE";
  private static final String QUOTE = "SELECT id FROM quote WHERE id = ? FOR UPDATE";
  private static final String ORDER = "SELECT id FROM sales_order WHERE id = ? FOR UPDATE";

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

  private long quote(DiscrepancyFixtures.Shop s, String status, String expiresOn)
      throws SQLException {
    try (var c = source.getConnection()) {
      return ClockFixtures.quote(c, s, 1, status, expiresOn);
    }
  }

  private Response waiting(
      String lockSql, long row, Instant before, Instant after, Supplier<Response> request)
      throws Exception {
    return BlockedRequest.whileLocked(source, clock, lockSql, row, before, after, request);
  }

  private static Supplier<Response> accept(DiscrepancyFixtures.Shop s, long quote) {
    return () ->
        given()
            .basePath("")
            .contentType(JSON)
            .body("{\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}")
            .post("/api/order/" + s.rosaToken() + "/quotes/" + quote + "/accept");
  }

  private static Supplier<Response> post(String path) {
    return () -> given().basePath("").post(path);
  }

  @Test
  void anAcceptanceThatWaitsPastTheCutoffGetsTheLaterDeliveryDate() throws Exception {
    var s = shop("quote-lock-cutoff");
    long id = quote(s, "sent", "2027-01-15");
    Instant after = manila("2026-11-16T16:00:00.1");

    var order =
        waiting(BUSINESS, s.tenant(), manila("2026-11-16T15:59:59.9"), after, accept(s, id))
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();

    assertEquals("2026-11-18", order.getString("deliveryDate"));
    assertEquals(after.toString(), order.getString("placedAt"));
  }

  @Test
  void anAcceptanceThatWaitsPastMidnightOfTheLastDayIsRefusedAsExpired() throws Exception {
    var s = shop("quote-lock-expiry");
    long id = quote(s, "sent", "2026-11-17");

    waiting(
            BUSINESS,
            s.tenant(),
            manila("2026-11-17T23:59:59"),
            manila("2026-11-18T00:00:01"),
            accept(s, id))
        .then()
        .statusCode(409)
        .body("detail", is("Quote is now expired"));
  }

  @Test
  @TestSecurity(
      user = "quote-lock-send",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-lock-send")})
  void aSendThatWaitsRecordsTheTimeItGotTheLock() throws Exception {
    var s = shop("quote-lock-send");
    long id = quote(s, "draft", "2027-01-15");
    Instant after = manila("2026-11-16T10:00:05");

    var view =
        waiting(
                QUOTE,
                id,
                manila("2026-11-16T10:00:00"),
                after,
                post("/api/quotes/" + id + "/send"))
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();

    assertEquals(after.toString(), view.getString("sentAt"));
  }

  @Test
  @TestSecurity(
      user = "quote-lock-cancel",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-lock-cancel")})
  void aCancelThatWaitsRecordsTheTimeItGotTheLock() throws Exception {
    var s = shop("quote-lock-cancel");
    long id = quote(s, "sent", "2027-01-15");
    Instant after = manila("2026-11-16T10:00:05");

    var view =
        waiting(
                QUOTE,
                id,
                manila("2026-11-16T10:00:00"),
                after,
                post("/api/quotes/" + id + "/cancel"))
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();

    assertEquals(after.toString(), view.getString("cancelledAt"));
  }

  @Test
  void aDeclineThatWaitsRecordsTheTimeItGotTheLock() throws Exception {
    var s = shop("quote-lock-decline");
    long id = quote(s, "sent", "2027-01-15");
    Instant after = manila("2026-11-16T10:00:05");

    var view =
        waiting(
                QUOTE,
                id,
                manila("2026-11-16T10:00:00"),
                after,
                post("/api/order/" + s.rosaToken() + "/quotes/" + id + "/decline"))
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();

    assertEquals(after.toString(), view.getString("declinedAt"));
  }

  @Test
  @TestSecurity(
      user = "quote-lock-create",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "quote-lock-create")})
  void aCreateThatWaitsRecordsTheTimeItGotTheLock() throws Exception {
    var s = shop("quote-lock-create");
    Instant after = manila("2026-11-16T10:00:05");
    Supplier<Response> create =
        () ->
            given()
                .basePath("")
                .contentType(JSON)
                .body(
                    "{\"resellerId\":"
                        + s.rosa()
                        + ",\"lines\":[{"
                        + baseOf(s.ham())
                        + ",\"quantity\":10}],\"expiresOn\":\"2027-01-15\"}")
                .post("/api/quotes");

    var view =
        waiting(BUSINESS, s.tenant(), manila("2026-11-16T10:00:00"), after, create)
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();

    assertEquals(after.toString(), view.getString("createdAt"));
  }

  @Test
  void aPlacementThatWaitsPastTheCutoffGetsTheLaterDeliveryDateAndTime() throws Exception {
    var s = shop("order-lock-place");
    Instant after = manila("2026-11-16T16:00:00.1");
    Supplier<Response> place =
        () ->
            ClockFixtures.json()
                .body(ClockFixtures.placeBody(s, ""))
                .post("/api/order/" + s.rosaToken() + "/orders");

    var order =
        waiting(BUSINESS, s.tenant(), manila("2026-11-16T15:59:59.9"), after, place)
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();

    assertEquals("2026-11-18", order.getString("deliveryDate"));
    assertEquals(after.toString(), order.getString("placedAt"));
  }

  /** Hours of 08:00 to 17:00 on the shop's business; 2026-11-16 is a Monday. */
  private void ordersOnlyFromEightToFive(DiscrepancyFixtures.Shop s) throws SQLException {
    try (var c = source.getConnection()) {
      org.junit.jupiter.api.Assertions.assertEquals(
          1,
          TestSql.execute(
              c,
              "UPDATE business SET order_window_start = '08:00', order_window_end = '17:00'"
                  + " WHERE id = ?",
              s.tenant()));
    }
  }

  private Supplier<Response> placement(DiscrepancyFixtures.Shop s) {
    return () ->
        ClockFixtures.json()
            .body(ClockFixtures.placeBody(s, ""))
            .post("/api/order/" + s.rosaToken() + "/orders");
  }

  @Test
  void aPlacementThatWaitsPastTheEndOfTheHoursIsRefused() throws Exception {
    var s = shop("order-lock-closes");
    ordersOnlyFromEightToFive(s);

    waiting(
            BUSINESS,
            s.tenant(),
            manila("2026-11-16T16:59:59.9"),
            manila("2026-11-16T17:00:00.1"),
            placement(s))
        .then()
        .statusCode(422)
        .body("detail", is("Ordering is closed"));
  }

  @Test
  void aPlacementThatWaitsUntilTheStartOfTheHoursIsAccepted() throws Exception {
    var s = shop("order-lock-opens");
    ordersOnlyFromEightToFive(s);
    Instant after = manila("2026-11-16T08:00:00.1");

    var order =
        waiting(BUSINESS, s.tenant(), manila("2026-11-16T07:59:59.9"), after, placement(s))
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();

    assertEquals(after.toString(), order.getString("placedAt"));
  }

  @Test
  @TestSecurity(
      user = "order-lock-confirm",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "order-lock-confirm")})
  void aConfirmThatWaitsRecordsTheTimeItGotTheLock() throws Exception {
    var s = shop("order-lock-confirm");
    Instant after = manila("2026-11-16T10:00:05");
    long id;
    try (var c = source.getConnection()) {
      id = DiscrepancyFixtures.order(c, s, s.rosa(), "placed", DiscrepancyFixtures.ham(s, "10")).id();
    }

    var view =
        waiting(
                ORDER,
                id,
                manila("2026-11-16T10:00:00"),
                after,
                post("/api/orders/" + id + "/confirm"))
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();

    assertEquals(after.toString(), view.getString("confirmedAt"));
  }
}
