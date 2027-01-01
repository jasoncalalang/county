package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.NotificationApi.count;
import static ph.com.ridgewell.county.api.NotificationApi.list;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.domain.NotificationRules;
import ph.com.ridgewell.county.domain.Wire;

/** What a member is shown of what the other side did (plan PI19, A-L1 and A-L2). */
@QuarkusTest
class NotificationListApiTest {
  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @BeforeEach
  void onTheShopsDay() {
    clock.pin(AT);
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private PaymentShop shop(String owner) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PaymentShop.make(c, owner);
    }
  }

  /** So many placements of the shop that happened at this moment; the id of each. */
  private List<Long> placements(PaymentShop s, int count, Instant at) throws SQLException {
    try (Connection c = source.getConnection()) {
      return NotificationFixtures.placements(c, s, count, at);
    }
  }

  private void sql(String sql, Object... args) throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, sql, args);
    }
  }

  // A-L1
  @Test
  @TestSecurity(
      user = "notification-list",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "notification-list")})
  void whatHappenedComesNewestFirstWithWhatItIsOfAndWhoDidIt() throws SQLException {
    var s = shop("notification-list");
    list("").then().statusCode(200).body("items", empty()).body("nextCursor", nullValue());
    long main;
    long cebu;
    long accepted;
    long declined;
    try (Connection c = source.getConnection()) {
      main = BranchFixtures.first(c, s.tenant());
      cebu = BranchFixtures.cebu(c, s.tenant());
      BranchFixtures.move(c, s.ben().id(), cebu);
      accepted = NotificationFixtures.sentQuote(c, s, s.ben().id(), 7);
      declined = NotificationFixtures.sentQuote(c, s, s.ben().id(), 8);
    }
    PaymentApi.cancelByLink(s.rosa().token(), s.rosa().placed()).then().statusCode(200);
    clock.pin(AT.plusSeconds(1));
    long order =
        NotificationApi.accept(s.ben().token(), accepted, UUID.randomUUID())
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    clock.pin(AT.plusSeconds(2));
    NotificationApi.decline(s.ben().token(), declined).then().statusCode(200);
    sql("UPDATE reseller SET name = 'Ben Cruz' WHERE id = ?", s.ben().id());
    long number;
    try (Connection c = source.getConnection()) {
      number =
          (Long) TestSql.one(c, "SELECT number FROM sales_order WHERE id = ?", order).get("number");
    }

    list("")
        .then()
        .statusCode(200)
        .header("Cache-Control", "no-store")
        .body("size()", is(2))
        .body("nextCursor", nullValue())
        .body("items.kind", contains("quote_declined", "quote_accepted", "order_cancelled"))
        .body(
            "items.at",
            contains("2026-12-31T02:00:02Z", "2026-12-31T02:00:01Z", "2026-12-31T02:00:00Z"))
        .body("items.orderId", contains(null, (int) order, (int) s.rosa().placed()))
        .body("items.orderNumber", contains(null, (int) number, 4))
        .body("items.quoteId", contains((int) declined, (int) accepted, null))
        .body("items.quoteNumber", contains(8, 7, null))
        .body("items.resellerId", contains((int) s.ben().id(), (int) s.ben().id(), (int) s.rosa().id()))
        .body("items.resellerName", contains("Ben Cruz", "Ben Cruz", "Rosa"))
        .body("items.branchId", contains((int) cebu, (int) cebu, (int) main))
        .body("items.unread", contains(true, true, true))
        .body("items[0].size()", is(11));
  }

  // A-L1
  @Test
  @TestSecurity(
      user = "notification-pages",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "notification-pages")})
  void aCursorGoesOnWhereThePageBeforeEnded() throws SQLException {
    var s = shop("notification-pages");
    var ids = placements(s, 51, AT);
    List<Long> walked = new ArrayList<>();
    String after = "";
    List<Integer> sizes = new ArrayList<>();
    while (after != null) {
      var page = list("?limit=20" + after).then().statusCode(200).extract().jsonPath();
      var items = page.getList("items.id", Long.class);
      sizes.add(items.size());
      walked.addAll(items);
      String next = page.getString("nextCursor");
      after = next == null ? null : "&after=" + next;
    }
    assertEquals(List.of(20, 20, 11), sizes);
    assertEquals(ids.reversed(), walked);
    assertEquals(50, list("").jsonPath().getList("items").size());
  }

  // A-L1
  @Test
  @TestSecurity(
      user = "notification-thirty",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "notification-thirty")})
  void whatIsOlderThanThirtyDaysIsNotShown() throws SQLException {
    var s = shop("notification-thirty");
    placements(s, 1, AT.minus(Duration.ofDays(30)).minusMillis(1));
    long last = placements(s, 1, AT.minus(Duration.ofDays(30))).getFirst();
    list("").then().statusCode(200).body("items.id", contains((int) last));
    clock.pin(AT.plusMillis(1));
    list("").then().statusCode(200).body("items", empty());
  }

  // A page asks no more of the database for many rows than for one: it is read every 30 seconds.
  @Test
  @TestSecurity(
      user = "notification-statements",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "notification-statements")})
  void aLongPageIsReadInAsManyStatementsAsAShortOne() throws SQLException {
    var s = shop("notification-statements");
    placements(s, 1, AT);
    int ofOne = CountStatementHook.statementsOf(() -> list("").then().statusCode(200));
    placements(s, 30, AT);
    assertEquals(ofOne, CountStatementHook.statementsOf(() -> list("").then().statusCode(200)));
  }

  /** The contract names every kind that the list can answer, and no other. */
  @Test
  void theKindsInTheContractAreThoseOfTheRules() {
    given()
        .basePath("")
        .accept("application/json")
        .get("/q/openapi")
        .then()
        .statusCode(200)
        .body(
            "components.schemas.NotificationView.properties.kind.enum",
            is(Arrays.stream(NotificationRules.Kind.values()).map(Wire::wire).toList()));
  }

  // A-L2
  @Test
  @TestSecurity(
      user = "notification-count",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "notification-count")})
  void whatIsUnreadIsCountedToAHundredAndNoFurtherBackThanTheList() throws SQLException {
    var s = shop("notification-count");
    count()
        .then()
        .statusCode(200)
        .header("Cache-Control", "no-store")
        .body("unread", is(0))
        .body("size()", is(1));
    placements(s, 1, AT.minus(Duration.ofDays(30)).minusMillis(1));
    placements(s, 1, AT.minus(Duration.ofDays(30)));
    count().then().statusCode(200).body("unread", is(1));
    placements(s, 98, AT);
    count().then().statusCode(200).body("unread", is(99));
    placements(s, 1, AT);
    count().then().statusCode(200).body("unread", is(100));
    placements(s, 1, AT);
    count().then().statusCode(200).body("unread", is(100));
  }
}
