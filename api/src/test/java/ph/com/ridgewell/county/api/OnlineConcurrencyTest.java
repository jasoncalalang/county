package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.paymongo.FakePayMongo;
import ph.com.ridgewell.county.paymongo.Sessions;

/**
 * Requests of one business that connect, disconnect or pay at the same moment (plan PI17, A-K1,
 * A-K2, B-P2a, B-P2c, B-P2e, B-P3b, B-P3e), and events, checks and answers that come at the same
 * moment (B-W3, B-D1, B-C1, B-P3c).
 */
@QuarkusTest
class OnlineConcurrencyTest {
  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");

  FakePayMongo payMongo;
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  @Test
  @TestSecurity(
      user = "online-at-once",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-at-once")})
  void twoKeysConnectedAtOnceLeaveOneConnectionAndTheOtherEnded() throws Exception {
    payMongo.reset();
    long tenant;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "online-at-once");
    }
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            holder ->
                TestSql.rows(holder, "SELECT id FROM business WHERE id = ? FOR UPDATE", tenant),
            true,
            List.of(
                () -> OnlineApi.connect(OnlineApi.testKey('a')),
                () -> OnlineApi.connect(OnlineApi.testKey('b'))));
    assertEquals(
        List.of(200, 200), answers.stream().map(answer -> answer.statusCode()).toList());
    assertEquals(2, payMongo.calls().size());

    try (Connection c = source.getConnection()) {
      var stored = OnlineFixtures.connections(c, tenant);
      assertEquals(2, stored.size());
      assertNotNull(stored.getFirst().get("ended_at"));
      assertNull(stored.getFirst().get("key_sealed"));
      assertNull(stored.getLast().get("ended_at"));
      assertNotNull(stored.getLast().get("key_sealed"));
      assertEquals(
          List.of("online_payments_mode null -> test", "online_payments_mode test -> test"),
          changes(c, tenant));
    }
  }

  /**
   * A disconnect that read the connection before it had the business would end the one already
   * replaced, answer "none" and leave the new one in use with its key (T24).
   */
  @Test
  @TestSecurity(
      user = "online-ends-at-once",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-ends-at-once")})
  void aDisconnectDuringAReplacementEndsTheConnectionThatReplaced() throws Exception {
    payMongo.reset();
    long tenant;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "online-ends-at-once");
    }
    OnlineApi.connect(OnlineApi.testKey('a')).then().statusCode(200);

    var answer =
        BlockedRequest.whileHeld(
            source, holder -> replaceConnection(holder, tenant), true, OnlineApi::disconnect);

    assertEquals(200, answer.statusCode());
    assertEquals("none", answer.jsonPath().getString("state"));
    try (Connection c = source.getConnection()) {
      var stored = OnlineFixtures.connections(c, tenant);
      assertEquals(2, stored.size());
      assertTrue(
          stored.stream().allMatch(each -> each.get("ended_at") != null),
          "A connection is still in use after a disconnect that answered none");
      assertTrue(stored.stream().allMatch(each -> each.get("key_sealed") == null));
    }
  }

  /** Behind a holder of the reseller, as every press is (B-P2c, T16). */
  @Test
  @TestSecurity(
      user = "online-pay-at-once",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-pay-at-once")})
  void twoPressesAtOnceMakeOneSession() throws Exception {
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, "online-pay-at-once");
    }
    var rosa = s.rosa();
    OnlineApi.connect(OnlineApi.testKey('a')).then().statusCode(200);
    payMongo.reset();
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            holder ->
                TestSql.rows(holder, "SELECT id FROM reseller WHERE id = ? FOR UPDATE", rosa.id()),
            true,
            List.of(
                () -> OnlineApi.pay(rosa.token(), rosa.thousand()),
                () -> OnlineApi.pay(rosa.token(), rosa.thousand())));
    assertEquals(1, payMongo.calls().size(), payMongo.calls().toString());
    try (Connection c = source.getConnection()) {
      var stored = OnlineFixtures.sessions(c, rosa.thousand());
      assertEquals(1, stored.size());
      for (var answer : answers)
        if (answer.statusCode() == 200)
          assertEquals(stored.getFirst().get("checkout_url"), answer.path("checkoutUrl"));
        else answer.then().statusCode(409).body("detail", containsString("is in progress"));
      assertTrue(answers.stream().anyMatch(answer -> answer.statusCode() == 200));
    }
  }

  /**
   * The answer to the first press comes when its session was given up and another is being made: the
   * database would refuse a second open one, with words that say nothing (B-P2e, T16).
   */
  @Test
  @TestSecurity(
      user = "online-pay-late",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-pay-late")})
  void aPressWhoseAnswerComesAfterItsSessionWasGivenUpOpensNothing() throws Exception {
    clock.pin(AT);
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, "online-pay-late");
    }
    var rosa = s.rosa();
    OnlineApi.connect(OnlineApi.testKey('a')).then().statusCode(200);
    payMongo.reset();
    var first = payMongo.holds(OnlineApi.testKey('a'));
    var pool = Executors.newFixedThreadPool(2);
    try {
      var one = pool.submit(() -> OnlineApi.pay(rosa.token(), rosa.thousand()));
      payMongo.awaitCalls(1);
      OnlineApi.connect(OnlineApi.testKey('b')).then().statusCode(200);
      var second = payMongo.holds(OnlineApi.testKey('b'));
      clock.pin(AT.plusSeconds(31));
      var two = pool.submit(() -> OnlineApi.pay(rosa.token(), rosa.thousand()));
      payMongo.awaitCalls(3);

      first.countDown();
      one.get(30, TimeUnit.SECONDS)
          .then()
          .statusCode(409)
          .body("detail", containsString("is in progress"));
      try (Connection c = source.getConnection()) {
        var stored = OnlineFixtures.sessions(c, rosa.thousand());
        assertEquals(
            List.of("abandoned", "creating"), stored.stream().map(each -> each.get("state")).toList());
        assertNull(stored.getFirst().get("provider_id"));
        assertNull(stored.getFirst().get("checkout_url"));
      }
      second.countDown();
      two.get(30, TimeUnit.SECONDS).then().statusCode(200);
    } finally {
      pool.shutdownNow();
      payMongo.reset();
    }
  }

  /** One session at a time, and no words of the database's (B-P3b, T16). */
  @Test
  @TestSecurity(
      user = "online-changed-at-once",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-changed-at-once")})
  void twoPressesAtOnceAfterTheAmountChangedMakeOneNewSession() throws Exception {
    clock.pin(AT);
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, "online-changed-at-once");
    }
    var rosa = s.rosa();
    OnlineApi.connect(OnlineApi.testKey('a')).then().statusCode(200);
    OnlineApi.paidAt(rosa.token(), rosa.thousand());
    PaymentApi.recorded(rosa.id(), "400", PaymentApi.line(rosa.thousand(), "400"));
    Supplier<Response> pay = () -> OnlineApi.pay(rosa.token(), rosa.thousand());
    payMongo.reset();
    var answers =
        new ArrayList<>(
            BlockedRequest.whileHeldByAll(
                source,
                holder ->
                    TestSql.rows(
                        holder, "SELECT id FROM reseller WHERE id = ? FOR UPDATE", rosa.id()),
                true,
                List.of(pay, pay)));
    assertEquals(List.of("expired", "open"), states(rosa.thousand()));
    assertEquals(1, made());

    // And one that comes while the other makes the new session.
    PaymentApi.recorded(rosa.id(), "100", PaymentApi.line(rosa.thousand(), "100"));
    clock.pin(AT.plusSeconds(31));
    payMongo.reset();
    var making = payMongo.holds("POST /v2/checkout_sessions");
    var pool = Executors.newSingleThreadExecutor();
    try {
      var first = pool.submit(pay::get);
      payMongo.awaitCalls(2);
      var second = pay.get();
      assertEquals(409, second.statusCode());
      answers.add(second);
      making.countDown();
      answers.add(first.get(30, TimeUnit.SECONDS));
    } finally {
      pool.shutdownNow();
    }
    assertEquals(List.of("expired", "expired", "open"), states(rosa.thousand()));
    assertEquals(1, made());

    for (var answer : answers)
      switch (answer.statusCode()) {
        case 200 -> {}
        case 409 -> answer.then().body("detail", containsString("is in progress"));
        default ->
            answer
                .then()
                .statusCode(503)
                .body("detail", is("Online payment is not available right now"));
      }
    assertTrue(answers.stream().filter(answer -> answer.statusCode() == 200).count() >= 2);
  }

  /** The wait begins before the call, so that two presses are one call (B-P3e, T15). */
  @Test
  @TestSecurity(
      user = "online-expiring-at-once",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-expiring-at-once")})
  void aPressDuringTheExpiryOfAnotherCallsNothing() throws Exception {
    clock.pin(AT);
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, "online-expiring-at-once");
    }
    var rosa = s.rosa();
    OnlineApi.connect(OnlineApi.testKey('a')).then().statusCode(200);
    String address = OnlineApi.paidAt(rosa.token(), rosa.thousand());
    PaymentApi.recorded(rosa.id(), "400", PaymentApi.line(rosa.thousand(), "400"));
    payMongo.reset();
    String session = address.substring(address.lastIndexOf('/') + 1);
    var expiring = payMongo.holds("POST /v1/checkout_sessions/" + session + "/expire");
    var pool = Executors.newFixedThreadPool(2);
    try {
      var first = pool.submit(() -> OnlineApi.pay(rosa.token(), rosa.thousand()));
      payMongo.awaitCalls(1);
      var second = pool.submit(() -> OnlineApi.pay(rosa.token(), rosa.thousand()));
      assertEquals(
          1, payMongo.callsOnce(second::isDone), "The second press called PayMongo as well");
      second
          .get(30, TimeUnit.SECONDS)
          .then()
          .statusCode(503)
          .body("detail", is("Online payment is not available right now"));
      expiring.countDown();
      first.get(30, TimeUnit.SECONDS).then().statusCode(200);
    } finally {
      pool.shutdownNow();
      payMongo.reset();
    }
    assertEquals(List.of("expired", "open"), states(rosa.thousand()));
  }

  private long made() {
    return payMongo.calls().stream()
        .filter(call -> call.operation().equals("POST /v2/checkout_sessions"))
        .count();
  }

  private List<Object> states(long order) throws SQLException {
    try (Connection c = source.getConnection()) {
      return OnlineFixtures.sessions(c, order).stream().map(each -> each.get("state")).toList();
    }
  }

  // B-W3, T6
  @Test
  @TestSecurity(
      user = "online-event-at-once",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-event-at-once")})
  void oneEventDeliveredTwiceAtOnceWritesOnePayment() throws Exception {
    clock.pin(AT);
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, "online-event-at-once");
    }
    var rosa = s.rosa();
    OnlineApi.connect(OnlineApi.liveKey('e')).then().statusCode(200);
    OnlineApi.paidAt(rosa.token(), rosa.thousand());
    var session = OnlineEventApi.opened(source, payMongo, rosa.thousand());
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            holder ->
                TestSql.rows(holder, "SELECT id FROM reseller WHERE id = ? FOR UPDATE", rosa.id()),
            true,
            List.of(() -> session.paid(AT, 100_000), () -> session.paid(AT, 100_000)));
    assertEquals(
        List.of(200, 200), answers.stream().map(answer -> answer.statusCode()).toList());
    try (Connection c = source.getConnection()) {
      assertEquals(
          1,
          TestSql.rows(c, "SELECT id FROM payment WHERE tenant_id = ?", s.tenant()).size());
      assertEquals(
          1,
          TestSql.rows(c, "SELECT id FROM payment_allocation WHERE tenant_id = ?", s.tenant())
              .size());
    }
  }

  // B-D1, T17: marking takes the order and not its reseller, so the order alone is between the two.
  @Test
  @TestSecurity(
      user = "online-event-marked",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-event-marked")})
  void moneyThatComesWhileItsOrderIsBeingMarkedPaidIsCredit() throws Exception {
    creditOnceItsOrderIsHeldBy(
        "UPDATE sales_order SET paid = true, paid_at = now() WHERE id = ?", "online-event-marked");
  }

  // B-D1, T17
  @Test
  @TestSecurity(
      user = "online-event-cancelled",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-event-cancelled")})
  void moneyThatComesWhileItsOrderIsBeingCancelledIsCredit() throws Exception {
    creditOnceItsOrderIsHeldBy(
        "UPDATE sales_order SET status = 'cancelled', cancelled_at = now() WHERE id = ?",
        "online-event-cancelled");
  }

  /** An event of 1,000.00 that waits for who writes this to its order, and finds it written. */
  private void creditOnceItsOrderIsHeldBy(String write, String subject) throws Exception {
    clock.pin(AT);
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, subject);
    }
    var rosa = s.rosa();
    OnlineApi.connect(OnlineApi.liveKey('m')).then().statusCode(200);
    OnlineApi.paidAt(rosa.token(), rosa.thousand());
    var session = OnlineEventApi.opened(source, payMongo, rosa.thousand());
    BlockedRequest.whileHeld(
            source,
            holder -> TestSql.execute(holder, write, rosa.thousand()),
            true,
            () -> session.paid(AT, 100_000))
        .then()
        .statusCode(200);
    PaymentApi.page(rosa.id(), "")
        .then()
        .statusCode(200)
        .body("items", hasSize(1))
        .body("items[0].amount", is(1000.0f))
        .body("items[0].unapplied", is(1000.0f))
        .body("items[0].allocations", hasSize(0));
  }

  /** Pay reads what the order owes only once who marks or cancels it is done (B-P2a, T17). */
  @Test
  @TestSecurity(
      user = "online-pay-closed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-pay-closed")})
  void aPressWhileItsOrderIsBeingMarkedPaidOrCancelledMakesNoSession() throws Exception {
    clock.pin(AT);
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, "online-pay-closed");
    }
    var rosa = s.rosa();
    OnlineApi.connect(OnlineApi.testKey('p')).then().statusCode(200);
    payMongo.reset();
    notPayableOnceItsOrderIsHeldBy(
        "UPDATE sales_order SET paid = true, paid_at = now() WHERE id = ?",
        rosa.token(),
        rosa.thousand());
    notPayableOnceItsOrderIsHeldBy(
        "UPDATE sales_order SET status = 'cancelled', cancelled_at = now() WHERE id = ?",
        rosa.token(),
        rosa.fiveHundred());
    assertEquals(List.of(), payMongo.calls());
  }

  /** A press that waits for who writes this to its order, and finds it written. */
  private void notPayableOnceItsOrderIsHeldBy(String write, String token, long order)
      throws Exception {
    BlockedRequest.whileHeld(
            source,
            holder -> TestSql.execute(holder, write, order),
            true,
            () -> OnlineApi.pay(token, order))
        .then()
        .statusCode(409)
        .body("detail", is("This order cannot be paid online"));
    assertEquals(List.of(), states(order));
  }

  /** The second reads when PayMongo was called only once the first has written it (B-C1, T15). */
  @Test
  @TestSecurity(
      user = "online-check-at-once",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-check-at-once")})
  void twoChecksAtOnceAreOneCall() throws Exception {
    clock.pin(AT);
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, "online-check-at-once");
    }
    var rosa = s.rosa();
    OnlineApi.connect(OnlineApi.testKey('a')).then().statusCode(200);
    OnlineApi.paidAt(rosa.token(), rosa.thousand());
    Supplier<Response> byLink = () -> OnlineApi.check(rosa.token(), rosa.thousand());
    Supplier<Response> byMember = () -> OnlineApi.checkAsMember(rosa.thousand());

    clock.pin(AT.plusSeconds(60));
    var answers = oneCallOf(rosa.id(), byLink, byMember);
    answers.getFirst().then().statusCode(200).body("waiting", is(true));
    answers
        .getLast()
        .then()
        .statusCode(409)
        .body("detail", is("PayMongo was asked less than a minute ago. Try again shortly."));

    clock.pin(AT.plusSeconds(120));
    answers = oneCallOf(rosa.id(), byMember, byLink);
    answers.getFirst().then().statusCode(200).body("onlinePayment.state", is("open"));
    answers.getLast().then().statusCode(200).body("waiting", is(true));
  }

  /** The answers of two requests, one behind the other at the reseller, that call PayMongo once. */
  private List<Response> oneCallOf(
      long reseller, Supplier<Response> first, Supplier<Response> second) throws Exception {
    payMongo.reset();
    var answers =
        BlockedRequest.whileChained(
            source,
            holder ->
                TestSql.rows(holder, "SELECT id FROM reseller WHERE id = ? FOR UPDATE", reseller),
            first,
            second);
    assertEquals(1, payMongo.calls().size(), payMongo.calls().toString());
    return answers;
  }

  /**
   * PayMongo's answer that a session is expired comes after its event has paid it: what was written
   * of the payment stays as it is (B-P3c, B-C1).
   */
  @Test
  @TestSecurity(
      user = "online-expired-late",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-expired-late")})
  void aSessionPaidWhilePayMongoIsAskedOfItIsNotExpiredByTheAnswer() throws Exception {
    clock.pin(AT);
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, "online-expired-late");
    }
    var rosa = s.rosa();
    OnlineApi.connect(OnlineApi.liveKey('x')).then().statusCode(200);
    payMongo.reset();

    OnlineApi.paidAt(rosa.token(), rosa.thousand());
    PaymentApi.recorded(rosa.id(), "400", PaymentApi.line(rosa.thousand(), "400"));
    paidBeforeTheAnswer(
            rosa.thousand(),
            "POST /v1/checkout_sessions/%s/expire",
            () -> OnlineApi.pay(rosa.token(), rosa.thousand()))
        .then()
        .statusCode(409)
        .body("detail", is("This order cannot be paid online"));

    OnlineApi.paidAt(rosa.token(), rosa.fiveHundred());
    clock.pin(AT.plusSeconds(60));
    paidBeforeTheAnswer(
            rosa.fiveHundred(),
            "GET /v1/checkout_sessions/%s",
            () -> OnlineApi.check(rosa.token(), rosa.fiveHundred()))
        .then()
        .statusCode(200)
        .body("waiting", is(false));
    PaymentApi.page(rosa.id(), "").then().body("items.online", is(List.of(true, true, false)));
  }

  /** The answer to a request whose call is told "expired", once the event of a payment was taken. */
  private Response paidBeforeTheAnswer(long order, String operation, Supplier<Response> request)
      throws Exception {
    var event = OnlineEventApi.opened(source, payMongo, order);
    payMongo.forgetsItsCalls();
    payMongo.answers(
        operation.formatted(event.session()),
        200,
        Sessions.read(Sessions.session(event.session(), "\"expired\"")));
    var held = payMongo.holds(operation.formatted(event.session()));
    var pool = Executors.newSingleThreadExecutor();
    try {
      var asking = pool.submit(request::get);
      payMongo.awaitCalls(1);
      event.paid(AT, 100_000).then().statusCode(200);
      var paid = session(order);
      assertEquals("paid", paid.get("state"));
      held.countDown();
      var answer = asking.get(30, TimeUnit.SECONDS);
      assertEquals(1, payMongo.calls().size(), payMongo.calls().toString());
      assertEquals(paid, session(order));
      event.paid(AT, 100_000).then().statusCode(200);
      return answer;
    } finally {
      pool.shutdownNow();
      payMongo.reset();
    }
  }

  /** The session an order was given last, with every column. */
  private Map<String, Object> session(long order) throws SQLException {
    try (Connection c = source.getConnection()) {
      return OnlineFixtures.sessions(c, order).getLast();
    }
  }

  /** What connecting another key writes under the business, in the holder's open transaction. */
  private static void replaceConnection(Connection holder, long tenant) throws SQLException {
    TestSql.rows(holder, "SELECT id FROM business WHERE id = ? FOR UPDATE", tenant);
    TestSql.execute(
        holder,
        "UPDATE payment_connection SET ended_at = now(), key_sealed = NULL WHERE tenant_id = ?",
        tenant);
    TestSql.execute(
        holder, OnlineFixtures.CONNECTION, tenant, "replaces".repeat(2), "v1.none.none", null);
  }

  private static List<String> changes(Connection c, long tenant) throws SQLException {
    return AuditRows.entries(c, tenant).stream()
        .flatMap(
            entry -> {
              try {
                return AuditRows.changes(c, AuditRows.id(entry, "id")).stream();
              } catch (SQLException e) {
                throw new AssertionError(e);
              }
            })
        .toList();
  }
}
