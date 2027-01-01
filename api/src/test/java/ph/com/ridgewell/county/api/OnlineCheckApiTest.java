package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.CapturedLog;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.paymongo.FakePayMongo;
import ph.com.ridgewell.county.paymongo.Sessions;
import ph.com.ridgewell.county.persistence.OnlineLog;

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

  // B-C2, T29: PayMongo has one account behind both keys, and the session is in it.
  @Test
  @TestSecurity(
      user = "online-check-key",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-check-key")})
  void aCheckAsksWithTheNewKeyForASessionOfTheKeyBefore() throws SQLException {
    var rosa = shop("online-check-key", OnlineApi.liveKey('c')).rosa();
    for (long order : List.of(rosa.thousand(), rosa.fiveHundred())) {
      String session = opened(rosa, order);
      payMongo.has(
          session, "\"active\"", Sessions.paid(session, order == rosa.thousand() ? 100_000 : 50_000));
    }
    OnlineApi.connect(OnlineApi.liveKey('d')).then().statusCode(200);
    payMongo.forgetsItsCalls();
    after(60);

    assertEquals(
        OnlineApi.notOffered(false), OnlineApi.check(rosa.token(), rosa.thousand()).asString());
    OnlineApi.checkAsMember(rosa.fiveHundred())
        .then()
        .statusCode(200)
        .body("onlinePayment", nullValue())
        .body("payments", hasSize(1));
    assertEquals(
        List.of(OnlineApi.liveKey('d'), OnlineApi.liveKey('d')),
        payMongo.calls().stream().map(FakePayMongo.Call::key).toList());
    for (long order : List.of(rosa.thousand(), rosa.fiveHundred())) {
      assertEquals(List.of("paid"), column(order, "state"));
      OnlineEventApi.opened(source, payMongo, order).paid(AT, 100_000).then().statusCode(200);
    }
    PaymentApi.page(rosa.id(), "").then().body("items", hasSize(2));
  }

  // B-C2, T23: each says why, and a reseller is not told.
  @Test
  @TestSecurity(
      user = "online-check-cannot",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-check-cannot")})
  void aCheckThatTheAccountCannotAnswerChangesNothingAndTellsTheMemberWhy() throws SQLException {
    var s = shop("online-check-cannot", OnlineApi.liveKey('c'));
    var rosa = s.rosa();
    String session = opened(rosa, rosa.thousand());
    payMongo.has(session, "\"active\"", Sessions.paid(session, 100_000));

    try (var log = new CapturedLog(OnlineLog.class)) {
      OnlineApi.connect(OnlineApi.liveKey('e')).then().statusCode(200);
      payMongo.answers(read(session), 404, "{}");
      cannot(rosa, "PayMongo does not know this payment under the key now stored.", 2);

      OnlineApi.connect(OnlineApi.testKey('c')).then().statusCode(200);
      cannot(rosa, NOT_IN_THIS_MODE, 0);

      OnlineApi.connect(OnlineApi.liveKey('c')).then().statusCode(200);
      sql(
          "UPDATE payment_connection SET key_sealed = 'v1.none.none' WHERE tenant_id = ?"
              + " AND ended_at IS NULL",
          s.tenant());
      cannot(rosa, NOT_IN_THIS_MODE, 0);

      OnlineApi.disconnect().then().statusCode(200);
      cannot(rosa, NOT_IN_THIS_MODE, 0);
      assertEquals(List.of(), log.lines());
    }
    assertEquals(List.of("open"), column(rosa.thousand(), "state"));
    PaymentApi.page(rosa.id(), "").then().body("items", hasSize(0));
  }

  private static final String NOT_IN_THIS_MODE =
      "Online payments are not connected in this payment's mode, so PayMongo cannot be asked.";

  /** A link's check and then a member's, a minute later; PayMongo is called so often. */
  private void cannot(PaymentShop.Buyer rosa, String why, int calls) {
    payMongo.forgetsItsCalls();
    String offer = OnlineApi.offer(rosa.token(), rosa.thousand()).asString();
    after(60);
    assertEquals(offer, OnlineApi.check(rosa.token(), rosa.thousand()).asString(), why);
    after(120);
    OnlineApi.checkAsMember(rosa.thousand()).then().statusCode(409).body("detail", is(why));
    assertEquals(calls, payMongo.calls().size(), why);
    called = called.plusSeconds(120);
  }

  private void sql(String sql, Object... args) throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, sql, args);
    }
  }

  private static String expiry(String session) {
    return "POST /v1/checkout_sessions/" + session + "/expire";
  }

  /** What was open is then of an order that can be paid no more: cancelled, marked and paid. */
  private List<Long> settled(PaymentShop.Buyer rosa) throws SQLException {
    PaymentApi.cancel(rosa.placed()).then().statusCode(200);
    given()
        .basePath("")
        .post("/api/orders/" + rosa.threeHundred() + "/mark-paid")
        .then()
        .statusCode(200);
    PaymentApi.recorded(rosa.id(), "499.50", PaymentApi.line(rosa.fiveHundred(), "499.50"));
    payMongo.forgetsItsCalls();
    return List.of(rosa.placed(), rosa.threeHundred(), rosa.fiveHundred());
  }

  // B-C3, T17: nobody is to pay in it now, so it is closed where it can be paid.
  @Test
  @TestSecurity(
      user = "online-check-settled",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-check-settled")})
  void aCheckExpiresTheSessionOfAnOrderThatIsPaidOnlineNoMore() throws SQLException {
    var rosa = shop("online-check-settled", OnlineApi.testKey('c')).rosa();
    for (long order : List.of(rosa.placed(), rosa.threeHundred(), rosa.fiveHundred()))
      opened(rosa, order);
    for (long order : settled(rosa)) {
      String session = (String) column(order, "provider_id").getLast();
      // It is not expired on an answer that does not say so, and is asked for again.
      Runnable[] unsure = {
        () -> payMongo.answers(expiry(session), 400, "{}"),
        () ->
            payMongo.answers(
                expiry(session), 200, Sessions.read(Sessions.session(session, "\"active\"")))
      };
      for (var answer : unsure) {
        answer.run();
        called = called.plusSeconds(60);
        after(0);
        assertEquals(
            OnlineApi.notOffered(true), OnlineApi.check(rosa.token(), order).asString());
        assertEquals(List.of("open"), column(order, "state"));
      }
      payMongo.answersAgain();
      payMongo.forgetsItsCalls();
      called = called.plusSeconds(60);
      after(0);
      OnlineApi.checkAsMember(order).then().statusCode(200).body("onlinePayment", nullValue());
      assertEquals(List.of(read(session), expiry(session)), operations());
      assertEquals(List.of("expired"), column(order, "state"));
    }
  }

  // B-C3, T17
  @Test
  @TestSecurity(
      user = "online-check-credit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-check-credit")})
  void whatWasPaidForAnOrderThatTakesNoMoneyIsFoundAsCredit() throws SQLException {
    var rosa = shop("online-check-credit", OnlineApi.liveKey('c')).rosa();
    String session = opened(rosa, rosa.placed());
    payMongo.has(session, "\"active\"", Sessions.paid(session, 20_000));
    settled(rosa);
    after(60);
    assertEquals(
        OnlineApi.notOffered(false), OnlineApi.check(rosa.token(), rosa.placed()).asString());
    assertEquals(List.of(read(session)), operations());
    PaymentApi.page(rosa.id(), "")
        .then()
        .body("items[0].online", is(true))
        .body("items[0].amount", is(200.0f))
        .body("items[0].unapplied", is(200.0f));
  }

  private static final String NOT_UNDERSTOOD =
      "PayMongo's answer was not understood. Nothing was changed.";
  private static final String NO_ANSWER = "PayMongo did not answer. Try again.";

  /** What a check hears, what a member is then told, and what is in the log for it; null for none. */
  private record Failure(Runnable answer, String says, String logged) {}

  // B-C4, T14, T23, T31
  @Test
  @TestSecurity(
      user = "online-check-failed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-check-failed")})
  void aCheckThatIsNotAnsweredChangesNothingAndSaysSoToTheMemberAlone() throws SQLException {
    var rosa = shop("online-check-failed", OnlineApi.liveKey('c')).rosa();
    String session = opened(rosa, rosa.thousand());
    PaymentApi.recorded(rosa.id(), "400", PaymentApi.line(rosa.thousand(), "400"));
    String told = "what PayMongo tells of it was NOT_UNDERSTOOD";
    Map<String, Failure> failures = new LinkedHashMap<>();
    failures.put(
        "another status",
        new Failure(() -> payMongo.has(session, "\"canceled\""), NOT_UNDERSTOOD, told));
    failures.put(
        "a payment in dollars",
        new Failure(
            () ->
                payMongo.has(
                    session,
                    "\"active\"",
                    Sessions.payment("\"pay_1\"", "\"paid\"", "100000", "\"USD\"", null)),
            NOT_UNDERSTOOD,
            told));
    failures.put(
        "unknown",
        new Failure(
            () -> payMongo.answers(404, "{}"), NOT_UNDERSTOOD, "PayMongo's answer was UNKNOWN"));
    failures.put(
        "refused",
        new Failure(
            () -> payMongo.answers(400, "{}"), NOT_UNDERSTOOD, "PayMongo's answer was REFUSED"));
    failures.put("down", new Failure(payMongo::hangsUp, NO_ANSWER, null));
    failures.put("at fault", new Failure(() -> payMongo.answers(500, "{}"), NO_ANSWER, null));
    failures.put(
        "a rejected key",
        new Failure(
            () -> payMongo.answers(401, "{}"),
            "PayMongo no longer accepts the stored key. The owner replaces it in Settings.",
            null));

    String line = "WARN Online payments: session " + column(rosa.thousand(), "id").getLast() + ", ";
    String offer = OnlineApi.offered("600.00", false, true);
    for (var failure : failures.entrySet())
      try (var log = new CapturedLog(OnlineLog.class)) {
        String name = failure.getKey();
        var expected = failure.getValue();
        payMongo.answersAgain();
        payMongo.forgetsItsCalls();
        expected.answer().run();
        List<String> lines =
            expected.logged() == null ? List.of() : List.of(line + expected.logged());

        after(60);
        assertEquals(offer, OnlineApi.check(rosa.token(), rosa.thousand()).asString(), name);
        assertEquals(lines, log.lines(), name);
        assertEquals(Set.of(read(session)), new HashSet<>(operations()), name);
        int calls = payMongo.calls().size();
        after(70);
        OnlineApi.checkAsMember(rosa.thousand())
            .then()
            .statusCode(409)
            .body("detail", is("PayMongo was asked less than a minute ago. Try again shortly."));
        assertEquals(calls, payMongo.calls().size(), name);
        after(120);
        OnlineApi.checkAsMember(rosa.thousand())
            .then()
            .statusCode(503)
            .body("detail", is(expected.says()));
        // Java's client asks once more itself when it is hung up on.
        assertEquals(Set.of(read(session)), new HashSet<>(operations()), name);
        assertEquals(2 * calls, payMongo.calls().size(), name);

        OnlineApi.pay(rosa.token(), rosa.thousand()).then().statusCode(503);
        assertFalse(operations().contains("POST /v2/checkout_sessions"), name);
        assertEquals(List.of("open"), column(rosa.thousand(), "state"), name);
        called = called.plusSeconds(120);
      }
    PaymentApi.page(rosa.id(), "").then().body("items", hasSize(1));
  }

  /** PayMongo answered the question, and will not close it now: a later check asks again. */
  @Test
  @TestSecurity(
      user = "online-check-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-check-refused")})
  void anExpiryThatPayMongoRefusesACheckIsNoFailure() throws SQLException {
    var rosa = shop("online-check-refused", OnlineApi.testKey('c')).rosa();
    String session = opened(rosa, rosa.placed());
    settled(rosa);
    payMongo.answers(expiry(session), 400, "{}");
    after(60);
    try (var log = new CapturedLog(OnlineLog.class)) {
      OnlineApi.checkAsMember(rosa.placed())
          .then()
          .statusCode(200)
          .body("onlinePayment.state", is("open"));
      assertEquals(List.of(), log.lines());
    }
    assertEquals(List.of(read(session), expiry(session)), operations());

    // One that it does not understand, or does not answer, is.
    payMongo.answers(expiry(session), 500, "{}");
    after(120);
    OnlineApi.checkAsMember(rosa.placed()).then().statusCode(503).body("detail", is(NO_ANSWER));
    payMongo.answers(expiry(session), 404, "{}");
    after(180);
    OnlineApi.checkAsMember(rosa.placed())
        .then()
        .statusCode(503)
        .body("detail", is(NOT_UNDERSTOOD));
    assertEquals(List.of("open"), column(rosa.placed(), "state"));
  }
}
