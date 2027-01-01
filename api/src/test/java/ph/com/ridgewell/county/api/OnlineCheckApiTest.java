package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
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
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.paymongo.FakePayMongo;
import ph.com.ridgewell.county.paymongo.Sessions;

/**
 * Asking PayMongo for a payment whose event did not come, by the link and by a member of the
 * business (plan PI17, B-C1 to B-C4).
 */
@QuarkusTest
class OnlineCheckApiTest {
  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");

  /** When county last called PayMongo for a session here; from a minute later it may ask again. */
  private Instant called = AT;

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
    clock.release();
    payMongo.reset();
  }

  private PaymentShop shop(String subject, String key) throws SQLException {
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, subject);
    }
    OnlineApi.connect(key).then().statusCode(200);
    return s;
  }

  /** A session of this order that waits for its payment; what PayMongo calls it. */
  private String opened(PaymentShop.Buyer buyer, long order) throws SQLException {
    OnlineApi.paidAt(buyer.token(), order);
    payMongo.forgetsItsCalls();
    return (String) column(order, "provider_id").getLast();
  }

  /** So many seconds after PayMongo was called last. */
  private void after(int seconds) {
    clock.pin(called.plusSeconds(seconds));
  }

  private List<Object> column(long order, String column) throws SQLException {
    try (Connection c = source.getConnection()) {
      return OnlineFixtures.sessions(c, order).stream().map(each -> each.get(column)).toList();
    }
  }

  private List<String> operations() {
    return payMongo.calls().stream().map(FakePayMongo.Call::operation).toList();
  }

  private static String read(String session) {
    return "GET /v1/checkout_sessions/" + session;
  }

  // B-C1
  @Test
  @TestSecurity(
      user = "online-check-link",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-check-link")})
  void theLinksCheckRecordsAPaymentWhoseEventDidNotCome() throws SQLException {
    var rosa = shop("online-check-link", OnlineApi.liveKey('c')).rosa();
    String session = opened(rosa, rosa.thousand());
    var event = OnlineEventApi.opened(source, payMongo, rosa.thousand());
    payMongo.has(session, "\"active\"", Sessions.paid(session, 100_000));
    after(60);

    for (int time = 1; time <= 2; time++) {
      var answer = OnlineApi.check(rosa.token(), rosa.thousand());
      answer.then().statusCode(200).header("Cache-Control", "no-store");
      assertEquals(OnlineApi.notOffered(false), answer.asString());
    }
    assertEquals(List.of(read(session)), operations());
    assertEquals(OnlineApi.liveKey('c'), payMongo.calls().getFirst().key());
    assertEquals(List.of("paid"), column(rosa.thousand(), "state"));
    event.paid(AT, 100_000).then().statusCode(200);
    PaymentApi.page(rosa.id(), "")
        .then()
        .body("items", hasSize(1))
        .body("items[0].online", is(true))
        .body("items[0].reference", is(Sessions.paymentOf(session)));
  }

  // B-C1
  @Test
  @TestSecurity(
      user = "online-check-member",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-check-member")})
  void aMembersCheckRecordsItAndShowsTheOrderAsItIsThen() throws SQLException {
    var rosa = shop("online-check-member", OnlineApi.liveKey('c')).rosa();
    String session = opened(rosa, rosa.thousand());
    payMongo.has(session, "\"active\"", Sessions.paid(session, 100_000));
    after(60);
    OnlineApi.checkAsMember(rosa.thousand())
        .then()
        .statusCode(200)
        .body("id", is((int) rosa.thousand()))
        .body("onlinePayment", nullValue())
        .body("paymentStatus", is("paid"))
        .body("payments", hasSize(1))
        .body("payments[0].online", is(true));
    assertEquals(List.of(read(session)), operations());
  }

  // B-C1
  @Test
  @TestSecurity(
      user = "online-check-expired",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-check-expired")})
  void aCheckClosesASessionThatPayMongoSaysIsExpired() throws SQLException {
    var rosa = shop("online-check-expired", OnlineApi.testKey('c')).rosa();
    payMongo.has(opened(rosa, rosa.thousand()), "\"expired\"");
    payMongo.has(opened(rosa, rosa.fiveHundred()), "\"expired\"");
    after(60);
    assertEquals(
        OnlineApi.offered("1000.00", true, false),
        OnlineApi.check(rosa.token(), rosa.thousand()).asString());
    OnlineApi.checkAsMember(rosa.fiveHundred())
        .then()
        .statusCode(200)
        .body("onlinePayment", nullValue());
    for (long order : List.of(rosa.thousand(), rosa.fiveHundred()))
      assertEquals(List.of("expired"), column(order, "state"));
    assertEquals(2, payMongo.calls().size());
  }

  /** A page that is loaded again and again is one call in a minute, and making it was one (T15). */
  @Test
  @TestSecurity(
      user = "online-check-active",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-check-active")})
  void aSessionThatIsNotPaidStaysAndIsAskedForOnceInAMinute() throws SQLException {
    var rosa = shop("online-check-active", OnlineApi.testKey('c')).rosa();
    String session = opened(rosa, rosa.thousand());
    String waiting = OnlineApi.offered("1000.00", true, true);

    after(59);
    assertEquals(waiting, OnlineApi.check(rosa.token(), rosa.thousand()).asString());
    assertEquals(List.of(), operations());
    after(60);
    OnlineApi.checkAsMember(rosa.thousand())
        .then()
        .statusCode(200)
        .body("onlinePayment.state", is("open"))
        .body("onlinePayment.amount", is(1000.0f));
    assertEquals(List.of(read(session)), operations());

    called = AT.plusSeconds(60);
    for (int second : new int[] {1, 30, 59}) {
      after(second);
      assertEquals(waiting, OnlineApi.check(rosa.token(), rosa.thousand()).asString());
    }
    assertEquals(1, payMongo.calls().size());
    after(60);
    assertEquals(waiting, OnlineApi.check(rosa.token(), rosa.thousand()).asString());
    assertEquals(List.of(read(session), read(session)), operations());
    assertEquals(List.of("open"), column(rosa.thousand(), "state"));
  }

  /** A look at the session is no reason to keep a payer waiting, nor to let them call again (B-P3e). */
  @Test
  @TestSecurity(
      user = "online-check-press",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-check-press")})
  void aCheckNeitherStartsNorEndsTheWaitOfAPress() throws SQLException {
    var rosa = shop("online-check-press", OnlineApi.testKey('c')).rosa();
    String session = opened(rosa, rosa.thousand());
    String expiry = "POST /v1/checkout_sessions/" + session + "/expire";
    PaymentApi.recorded(rosa.id(), "400", PaymentApi.line(rosa.thousand(), "400"));
    payMongo.has(
        session,
        "\"active\"",
        Sessions.payment("\"pay_1\"", "\"pending\"", "100000", "\"PHP\"", null));
    after(61);
    OnlineApi.check(rosa.token(), rosa.thousand()).then().statusCode(200);
    after(62);
    OnlineApi.pay(rosa.token(), rosa.thousand()).then().statusCode(409);
    assertEquals(List.of(read(session), expiry, read(session)), operations());

    payMongo.forgetsItsCalls();
    after(62 + 29);
    OnlineApi.pay(rosa.token(), rosa.thousand()).then().statusCode(503);
    assertEquals(List.of(), operations());
    after(121);
    OnlineApi.check(rosa.token(), rosa.thousand()).then().statusCode(200);
    OnlineApi.pay(rosa.token(), rosa.thousand()).then().statusCode(409);
    assertEquals(List.of(read(session), expiry, read(session)), operations());
  }

  // B-C1
  @Test
  @TestSecurity(
      user = "online-check-none",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-check-none")})
  void anOrderWithNoOpenSessionIsAnsweredAndNobodyIsCalled() throws SQLException {
    var rosa = shop("online-check-none", OnlineApi.testKey('c')).rosa();
    payMongo.hangsUp();
    OnlineApi.pay(rosa.token(), rosa.fiveHundred()).then().statusCode(503);
    payMongo.answersAgain();
    payMongo.forgetsItsCalls();
    after(61);
    for (long order : List.of(rosa.thousand(), rosa.fiveHundred())) {
      OnlineApi.check(rosa.token(), order)
          .then()
          .statusCode(200)
          .body("offered", is(true))
          .body("waiting", is(false));
      OnlineApi.checkAsMember(order).then().statusCode(200).body("onlinePayment", nullValue());
    }
    assertEquals(List.of(), operations());
    assertEquals(List.of("creating"), column(rosa.fiveHundred(), "state"));
  }
}
