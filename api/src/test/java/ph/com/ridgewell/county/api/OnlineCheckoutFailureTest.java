package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.CapturedLog;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.paymongo.FakePayMongo;
import ph.com.ridgewell.county.paymongo.ShortDeadline;
import ph.com.ridgewell.county.persistence.OnlineLog;

/** Pay when no session can be made (plan PI17, B-P2a to B-P2f). */
@QuarkusTest
class OnlineCheckoutFailureTest {
  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");
  private static final String NOT_NOW = "Online payment is not available right now";
  private static final String IN_PROGRESS =
      "A payment for this order is in progress. Try again in a few minutes.";

  /** The deadline and what the rest of a request may take, well under the fake's stall. */
  private static final Duration LONGEST = ShortDeadline.DEADLINE.plusSeconds(3);

  FakePayMongo payMongo;
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @BeforeEach
  void onTheShopsDay() {
    clock.pin(AT);
    payMongo.reset();
  }

  @AfterEach
  void release() {
    payMongo.reset();
    clock.release();
  }

  private PaymentShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PaymentShop.make(c, subject);
    }
  }

  /** The same, connected with a test key, and nothing called since. */
  private PaymentShop connected(String subject) throws SQLException {
    var s = shop(subject);
    OnlineApi.connect(OnlineApi.testKey('p')).then().statusCode(200);
    payMongo.reset();
    return s;
  }

  private void sql(String sql, Object... args) throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, sql, args);
    }
  }

  private List<Map<String, Object>> sessions(long order) throws SQLException {
    try (Connection c = source.getConnection()) {
      return OnlineFixtures.sessions(c, order);
    }
  }

  private static void refused(int status, String says, Response answer) {
    answer
        .then()
        .statusCode(status)
        .contentType("application/problem+json")
        .body("detail", is(says))
        .body("errors", aMapWithSize(0));
  }

  // B-P2a
  @Test
  @TestSecurity(
      user = "online-pay-not",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-pay-not")})
  void anOrderThatIsNotOfferedIsRefusedAndNobodyIsCalled() throws SQLException {
    var s = connected("online-pay-not");
    var rosa = s.rosa();
    PaymentApi.cancel(rosa.placed()).then().statusCode(200);
    sql("UPDATE sales_order SET paid = true, paid_at = now() WHERE id = ?", rosa.threeHundred());
    PaymentApi.recorded(rosa.id(), "500", PaymentApi.line(rosa.fiveHundred(), "500"));
    PaymentApi.recorded(rosa.id(), "999.01", PaymentApi.line(rosa.thousand(), "999.01"));
    for (long order :
        List.of(rosa.placed(), rosa.threeHundred(), rosa.fiveHundred(), rosa.thousand())) {
      refused(409, "This order cannot be paid online", OnlineApi.pay(rosa.token(), order));
      assertEquals(List.of(), sessions(order));
    }
    assertEquals(List.of(), payMongo.calls());
  }

  // B-P2a
  @Test
  @TestSecurity(
      user = "online-pay-none",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-pay-none")})
  void withoutAConnectionThatOpensPayIsRefusedAndNobodyIsCalled() throws SQLException {
    var s = shop("online-pay-none");
    var rosa = s.rosa();
    String says = "Online payment is not available";
    refused(409, says, OnlineApi.pay(rosa.token(), rosa.thousand()));
    OnlineApi.connect(OnlineApi.testKey('p')).then().statusCode(200);
    payMongo.reset();
    sql("UPDATE payment_connection SET webhook_sealed = key_sealed WHERE tenant_id = ?", s.tenant());
    refused(409, says, OnlineApi.pay(rosa.token(), rosa.thousand()));
    OnlineApi.disconnect().then().statusCode(200);
    refused(409, says, OnlineApi.pay(rosa.token(), rosa.thousand()));
    assertEquals(List.of(), sessions(rosa.thousand()));
    assertEquals(List.of(), payMongo.calls());
  }

  // B-P2b, T14
  @Test
  @TestSecurity(
      user = "online-pay-down",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-pay-down")})
  void whatIsNoAnswerOfPayMongosIsA503InTimeAndTheSessionIsStillBeingMade() throws Exception {
    var s = connected("online-pay-down");
    var rosa = s.rosa();
    String address = FakePayMongo.CHECKOUT + "/cs_1";
    Map<String, Runnable> failures = new LinkedHashMap<>();
    failures.put("status 500", () -> payMongo.answers(500, "{}"));
    failures.put("no id", () -> payMongo.answers(200, made("null", "\"" + address + "\"")));
    failures.put("no address", () -> payMongo.answers(200, made("\"cs_1\"", "null")));
    failures.put("a redirect", () -> payMongo.redirectsTo("/v1/webhooks"));
    failures.put("a hang-up", payMongo::hangsUp);
    failures.put("a stall before the headers", payMongo::stallsBeforeItsHeaders);
    failures.put("a stall in the body", payMongo::stallsInItsBody);

    Object first = null;
    var at = AT;
    for (var failure : failures.entrySet()) {
      payMongo.reset();
      failure.getValue().run();
      clock.pin(at);
      long start = System.nanoTime();
      refused(503, NOT_NOW, OnlineApi.pay(rosa.token(), rosa.thousand()));
      var took = Duration.ofNanos(System.nanoTime() - start);
      assertTrue(took.compareTo(LONGEST) < 0, failure.getKey() + " took " + took);
      assertEquals(1, payMongo.calls().size(), failure.getKey());
      var stored = sessions(rosa.thousand());
      assertEquals(1, stored.size(), failure.getKey());
      var session = stored.getFirst();
      assertEquals("creating", session.get("state"), failure.getKey());
      assertNull(session.get("checkout_url"));
      if (first == null) first = session.get("id");
      assertEquals(first, session.get("id"));
      at = at.plusSeconds(31);
    }
  }

  // B-P2b, T14
  @Test
  @TestSecurity(
      user = "online-pay-stall",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-pay-stall")})
  void whilePayMongoStallsAPaymentOfTheResellerAndACancelOfTheOrderFinish() throws Exception {
    var s = connected("online-pay-stall");
    var rosa = s.rosa();
    payMongo.stallsBeforeItsHeaders();
    var pool = Executors.newSingleThreadExecutor();
    try {
      var paying = pool.submit(() -> OnlineApi.pay(rosa.token(), rosa.placed()));
      payMongo.awaitCall();
      PaymentApi.recorded(rosa.id(), "100", PaymentApi.line(rosa.placed(), "100"));
      PaymentApi.cancel(rosa.placed()).then().statusCode(200);
      assertFalse(paying.isDone(), "the payment and the cancel waited for PayMongo");
      refused(503, NOT_NOW, paying.get(30, TimeUnit.SECONDS));
    } finally {
      pool.shutdownNow();
    }
  }

  private void after(Duration time) {
    clock.pin(AT.plus(time));
  }

  /** The keys of the calls that had PayMongo make a session, in order. */
  private List<String> keys() {
    return payMongo.calls().stream()
        .filter(call -> call.operation().equals("POST /v2/checkout_sessions"))
        .map(FakePayMongo.Call::idempotencyKey)
        .toList();
  }

  // B-P2c, T16
  @Test
  @TestSecurity(
      user = "online-pay-lost",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-pay-lost")})
  void aLostAnswerIsAskedForAgainWithTheSameKeyOnceHalfAMinuteHasPassed() throws SQLException {
    var rosa = connected("online-pay-lost").rosa();
    payMongo.losesItsAnswers();
    refused(503, NOT_NOW, OnlineApi.pay(rosa.token(), rosa.thousand()));
    payMongo.answersAgain();

    for (int seconds : List.of(0, 1, 29)) {
      after(Duration.ofSeconds(seconds));
      refused(409, IN_PROGRESS, OnlineApi.pay(rosa.token(), rosa.thousand()));
    }
    assertEquals(1, payMongo.calls().size());

    after(Duration.ofSeconds(30));
    String address = OnlineApi.paidAt(rosa.token(), rosa.thousand());
    assertEquals(2, payMongo.calls().size());
    assertEquals(
        payMongo.calls().getFirst(), payMongo.calls().getLast(), "the same key, amount and page");
    var stored = sessions(rosa.thousand());
    assertEquals(1, stored.size());
    assertEquals("open", stored.getFirst().get("state"));
    assertEquals(address, stored.getFirst().get("checkout_url"));
    assertEquals(
        AT.plusSeconds(30), AuditRows.instant(stored.getFirst().get("called_at")));
  }

  // B-P2c: PayMongo keeps a key for 24 hours, and then would make a second session by it.
  @Test
  @TestSecurity(
      user = "online-pay-given-up",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-pay-given-up")})
  void aSessionWhoseMakingWasNeverAnsweredIsGivenUpAfter23Hours() throws SQLException {
    var rosa = connected("online-pay-given-up").rosa();
    payMongo.losesItsAnswers();
    refused(503, NOT_NOW, OnlineApi.pay(rosa.token(), rosa.thousand()));
    after(Duration.ofHours(23));
    refused(503, NOT_NOW, OnlineApi.pay(rosa.token(), rosa.thousand()));
    assertEquals(1, keys().stream().distinct().count());
    assertEquals(1, sessions(rosa.thousand()).size());

    payMongo.answersAgain();
    after(Duration.ofHours(23).plusSeconds(30));
    String address = OnlineApi.paidAt(rosa.token(), rosa.thousand());
    assertEquals(3, keys().size());
    assertEquals(2, keys().stream().distinct().count());
    var stored = sessions(rosa.thousand());
    assertEquals(2, stored.size());
    var given = stored.getFirst();
    assertEquals("abandoned", given.get("state"));
    assertNull(given.get("checkout_url"));
    assertEquals(
        AT.plus(Duration.ofHours(23)).plusSeconds(30), AuditRows.instant(given.get("closed_at")));
    assertEquals("open", stored.getLast().get("state"));
    assertEquals(address, stored.getLast().get("checkout_url"));
  }

  // B-P2d, T30: no session exists after a refusal, and PayMongo may have kept the refusal by its key.
  @Test
  @TestSecurity(
      user = "online-pay-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-pay-refused")})
  void aRefusalIsAskedAboutOnceInHalfAMinuteAndThenWithANewKey() throws SQLException {
    var rosa = connected("online-pay-refused").rosa();
    payMongo.refusesToMake();
    try (var log = new CapturedLog(OnlineLog.class)) {
      refused(503, NOT_NOW, OnlineApi.pay(rosa.token(), rosa.thousand()));
      var refused = sessions(rosa.thousand());
      for (int press = 1; press <= 10; press++) {
        after(Duration.ofSeconds(press * 2));
        refused(409, IN_PROGRESS, OnlineApi.pay(rosa.token(), rosa.thousand()));
      }
      assertEquals(1, payMongo.calls().size());
      assertEquals(1, refused.size());
      assertEquals(refused, sessions(rosa.thousand()));
      Object id = refused.getFirst().get("id");
      assertEquals(
          List.of("WARN Online payments: session " + id + ", PayMongo's answer was REFUSED"),
          log.lines());

      payMongo.answersAgain();
      after(Duration.ofSeconds(31));
      OnlineApi.paidAt(rosa.token(), rosa.thousand());
      var stored = sessions(rosa.thousand());
      assertEquals(1, stored.size());
      assertEquals(id, stored.getFirst().get("id"));
      assertEquals("open", stored.getFirst().get("state"));
      assertEquals(2, keys().size());
      assertEquals(2, keys().stream().distinct().count());
      assertEquals(
          payMongo.calls().getFirst().body(), payMongo.calls().getLast().body(), "the same amount");
      assertEquals(1, log.lines().size());
    }
  }

  // B-P2d: after these a session may exist, or the next try may well make one.
  @Test
  @TestSecurity(
      user = "online-pay-same-key",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-pay-same-key")})
  void anyOtherFailureKeepsTheKeyOfTheRequest() throws SQLException {
    var rosa = connected("online-pay-same-key").rosa();
    try (var log = new CapturedLog(OnlineLog.class)) {
      int call = 0;
      for (int status : List.of(409, 429, 500, 404, 401)) {
        payMongo.answers(status, "{\"errors\":[{\"detail\":\"words of PayMongo\"}]}");
        after(Duration.ofSeconds(31L * call++));
        refused(503, NOT_NOW, OnlineApi.pay(rosa.token(), rosa.thousand()));
        assertEquals(call, keys().size());
      }
      assertEquals(1, keys().stream().distinct().count());
      var stored = sessions(rosa.thousand());
      assertEquals(1, stored.size());
      assertEquals(
          List.of(
              "WARN Online payments: session "
                  + stored.getFirst().get("id")
                  + ", PayMongo's answer was KEY_REJECTED"),
          log.lines(),
          "only what a person has to mend is told");
    }
  }

  // B-P2e, T16
  @Test
  @TestSecurity(
      user = "online-pay-over",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-pay-over")})
  void whatIsNoLongerBeingMadeIsLeftAsItIsByALateAnswer() throws Exception {
    var rosa = connected("online-pay-over").rosa();
    var late = lateAnswer(rosa, rosa.thousand(), "paid");
    refused(409, IN_PROGRESS, late);
    payMongo.refusesToMake();
    late = lateAnswer(rosa, rosa.placed(), "abandoned");
    refused(503, NOT_NOW, late);
  }

  /** Pay for an order whose session comes into this state while PayMongo is asked to make it. */
  private Response lateAnswer(PaymentShop.Buyer buyer, long order, String state) throws Exception {
    int before = payMongo.calls().size();
    var held = payMongo.holds(OnlineApi.testKey('p'));
    var pool = Executors.newSingleThreadExecutor();
    try {
      var paying = pool.submit(() -> OnlineApi.pay(buyer.token(), order));
      payMongo.awaitCalls(before + 1);
      sql("UPDATE payment_session SET state = ?, closed_at = now() WHERE order_id = ?", state, order);
      var stored = sessions(order);
      held.countDown();
      var answer = paying.get(30, TimeUnit.SECONDS);
      assertEquals(stored, sessions(order));
      return answer;
    } finally {
      pool.shutdownNow();
    }
  }

  // B-P2f, T13
  @Test
  @TestSecurity(
      user = "online-pay-elsewhere",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-pay-elsewhere")})
  void anAddressThatIsNotOfPayMongosCheckoutIsKeptNowhereAndHandedToNobody() throws SQLException {
    var rosa = connected("online-pay-elsewhere").rosa();
    String page = FakePayMongo.CHECKOUT + "/cs_1";
    List<String> wrong = new ArrayList<>();
    var at = AT;
    for (String address :
        List.of(
            "https://evil.example.test/cs_1",
            FakePayMongo.CHECKOUT + ".evil.example.test/cs_1",
            FakePayMongo.CHECKOUT + "@evil.example.test/cs_1",
            FakePayMongo.CHECKOUT + ":8443/cs_1",
            FakePayMongo.CHECKOUT,
            page.replace("https:", "http:"),
            "//checkout.example.test/cs_1",
            "javascript:alert(1)//" + page,
            page + "\\u00e9",
            page + "\\u0000",
            page + "x".repeat(501 - page.length()))) {
      payMongo.answers(200, made("\"cs_1\"", "\"" + address + "\""));
      clock.pin(at);
      var answer = OnlineApi.pay(rosa.token(), rosa.thousand());
      var session = sessions(rosa.thousand()).getLast();
      if (answer.statusCode() != 503
          || session.get("checkout_url") != null
          || session.get("provider_id") != null
          || !"creating".equals(session.get("state")))
        wrong.add(address + ": " + answer.statusCode() + " " + session.get("state"));
      at = at.plusSeconds(31);
    }
    assertEquals(List.of(), wrong);

    String longest = page + "x".repeat(500 - page.length());
    payMongo.answers(200, made("\"cs_1\"", "\"" + longest + "\""));
    clock.pin(at);
    assertEquals(longest, OnlineApi.paidAt(rosa.token(), rosa.thousand()));
  }

  /** What PayMongo answers to the making of a session, with these two as JSON. */
  private static String made(String id, String address) {
    return "{\"data\":{\"id\":" + id + ",\"attributes\":{\"checkout_url\":" + address + "}}}";
  }
}
