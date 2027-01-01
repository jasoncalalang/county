package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.paymongo.FakePayMongo;

/** Money that comes when the order, the session or the reseller is no longer as it was (B-D1). */
@QuarkusTest
class OnlineArrivalApiTest {
  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");

  FakePayMongo payMongo;
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @BeforeEach
  void onTheShopsDay() {
    clock.pin(AT);
    payMongo.reset();
  }

  @AfterEach
  void releaseClock() {
    payMongo.reset();
    clock.release();
  }

  private PaymentShop shop(String subject) throws SQLException {
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, subject);
    }
    OnlineApi.connect(OnlineApi.liveKey('d')).then().statusCode(200);
    return s;
  }

  private void sql(String sql, Object... args) throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, sql, args);
    }
  }

  /** The reseller has pressed Pay for the order. */
  private OnlineEventApi.Opened opened(PaymentShop.Buyer buyer, long order) throws SQLException {
    OnlineApi.paidAt(buyer.token(), order);
    return OnlineEventApi.opened(source, payMongo, order);
  }

  /** The newest payment of a reseller: what came, what of it is for an order, and what is credit. */
  private static void newest(long reseller, float amount, float line, float credit) {
    var payment =
        PaymentApi.page(reseller, "")
            .then()
            .statusCode(200)
            .body("items[0].online", is(true))
            .body("items[0].amount", is(amount))
            .body("items[0].unapplied", is(credit))
            .body("items[0].allocations", hasSize(line == 0 ? 0 : 1));
    if (line > 0) payment.body("items[0].allocations[0].amount", is(line));
  }

  // T17
  @Test
  @TestSecurity(
      user = "online-over",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-over")})
  void moneyForAnOrderThatNoLongerTakesItIsTheResellersCredit() throws SQLException {
    var rosa = shop("online-over").rosa();
    var cancelled = opened(rosa, rosa.placed());
    var marked = opened(rosa, rosa.threeHundred());
    var inCash = opened(rosa, rosa.fiveHundred());
    PaymentApi.cancel(rosa.placed()).then().statusCode(200);
    given()
        .basePath("")
        .post("/api/orders/" + rosa.threeHundred() + "/mark-paid")
        .then()
        .statusCode(200);
    PaymentApi.recorded(rosa.id(), "500", PaymentApi.line(rosa.fiveHundred(), "500"));

    cancelled.paid(AT, 20_000).then().statusCode(200);
    newest(rosa.id(), 200, 0, 200);
    marked.paid(AT, 30_000).then().statusCode(200);
    newest(rosa.id(), 300, 0, 300);
    inCash.paid(AT, 50_000).then().statusCode(200);
    newest(rosa.id(), 500, 0, 500);
    PaymentApi.receivable(rosa.id()).then().statusCode(200).body("credit", is(1000.0f));
  }

  // T17
  @Test
  @TestSecurity(
      user = "online-part",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-part")})
  void moneyForAnOrderPaidInPartMeanwhilePaysWhatIsLeftAndTheRestIsCredit() throws SQLException {
    var rosa = shop("online-part").rosa();
    var session = opened(rosa, rosa.thousand());
    PaymentApi.recorded(rosa.id(), "400", PaymentApi.line(rosa.thousand(), "400"));
    session.paid(AT, 100_000).then().statusCode(200);
    newest(rosa.id(), 1000, 600, 400);
    given()
        .basePath("")
        .get("/api/orders/" + rosa.thousand())
        .then()
        .body("paymentStatus", is("paid"))
        .body("amountPaid", is(1000.0f));
  }

  // T17
  @Test
  @TestSecurity(
      user = "online-closed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-closed")})
  void moneyThatComesIntoASessionCountyHadClosedIsStillRecorded() throws SQLException {
    var rosa = shop("online-closed").rosa();
    Map<String, Long> orders = new LinkedHashMap<>();
    orders.put("expired", rosa.fiveHundred());
    orders.put("abandoned", rosa.threeHundred());
    for (var each : orders.entrySet()) {
      var session = opened(rosa, each.getValue());
      sql(
          "UPDATE payment_session SET state = ?, closed_at = now() WHERE order_id = ?",
          each.getKey(),
          each.getValue());
      float owed = each.getValue() == rosa.fiveHundred() ? 500 : 300;
      session.paid(AT, (long) owed * 100).then().statusCode(200);
      newest(rosa.id(), owed, owed, 0);
      try (Connection c = source.getConnection()) {
        assertEquals("paid", OnlineFixtures.sessions(c, each.getValue()).getLast().get("state"));
      }
    }
  }

  // T17: the money came, whatever became of who paid it.
  @Test
  @TestSecurity(
      user = "online-gone",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-gone")})
  void moneyOfAResellerWhoseLinkNoLongerWorksIsRecorded() throws SQLException {
    var rosa = shop("online-gone").rosa();
    Map<String, Long> orders = new LinkedHashMap<>();
    orders.put("token_expires_at = '2026-12-01T00:00:00Z'", rosa.threeHundred());
    orders.put("token = '" + "N".repeat(22) + "'", rosa.fiveHundred());
    orders.put("status = 'blocked'", rosa.placed());
    Map<String, OnlineEventApi.Opened> sessions = new LinkedHashMap<>();
    for (var each : orders.entrySet()) sessions.put(each.getKey(), opened(rosa, each.getValue()));
    long centavos = 10_000;
    for (var each : sessions.entrySet()) {
      sql("UPDATE reseller SET " + each.getKey() + " WHERE id = ?", rosa.id());
      OnlineApi.offer(rosa.token(), rosa.placed()).then().statusCode(404);
      each.getValue().paid(AT, centavos).then().statusCode(200);
      newest(rosa.id(), centavos / 100f, centavos / 100f, 0);
      centavos += 100;
    }
  }

  // T17: nothing in an order's life waits for PayMongo.
  @Test
  @TestSecurity(
      user = "online-life",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-life")})
  void anOrderWithAnOpenSessionIsPaidAndCancelledWhilePayMongoIsDown() throws SQLException {
    var rosa = shop("online-life").rosa();
    opened(rosa, rosa.placed());
    payMongo.reset();
    payMongo.hangsUp();
    PaymentApi.recorded(rosa.id(), "50", PaymentApi.line(rosa.placed(), "50"));
    PaymentApi.cancel(rosa.placed())
        .then()
        .statusCode(200)
        .body("status", is("cancelled"))
        .body("onlinePayment.state", is("open"));
    assertEquals(List.of(), payMongo.calls());
  }

  @Test
  @TestSecurity(
      user = "online-voided",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-voided")})
  void aVoidedOnlinePaymentIsOwedAgainAndItsEventWritesNothing() throws SQLException {
    var rosa = shop("online-voided").rosa();
    var session = opened(rosa, rosa.thousand());
    session.paid(AT, 100_000).then().statusCode(200);
    long payment = PaymentApi.page(rosa.id(), "").jsonPath().getLong("items[0].id");
    PaymentApi.voided(payment, "\"Refunded at PayMongo\"").then().statusCode(200);
    session.paid(AT, 100_000).then().statusCode(200);
    given()
        .basePath("")
        .get("/api/orders/" + rosa.thousand())
        .then()
        .body("amountDue", is(1000.0f))
        .body("payments", hasSize(1));
    PaymentApi.page(rosa.id(), "").then().body("items", hasSize(1));
    assertEquals(
        OnlineApi.offered("1000.00", false, false),
        OnlineApi.offer(rosa.token(), rosa.thousand()).asString());
  }
}
