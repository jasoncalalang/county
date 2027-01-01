package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.ValidatableResponse;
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
import ph.com.ridgewell.county.paymongo.Sessions;

/** PayMongo tells county that a session was paid (plan PI17, B-W1 and B-W3). */
@QuarkusTest
class OnlineWebhookApiTest {
  /** Half past midnight of the next day in Manila. */
  private static final Instant AT = Instant.parse("2026-12-31T16:30:00Z");

  FakePayMongo payMongo;
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @BeforeEach
  void afterMidnightInManila() {
    clock.pin(AT);
    payMongo.reset();
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  /** A business that is connected with a live key. */
  private PaymentShop shop(String subject) throws SQLException {
    return shop(subject, OnlineApi.liveKey('w'));
  }

  private PaymentShop shop(String subject, String key) throws SQLException {
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, subject);
    }
    OnlineApi.connect(key).then().statusCode(200);
    return s;
  }

  private List<Object> payments(PaymentShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PaymentApi.stored(c, s.tenant());
    }
  }

  /** The reseller has pressed Pay for the order. */
  private OnlineEventApi.Opened opened(PaymentShop.Buyer buyer, long order) throws SQLException {
    OnlineApi.paidAt(buyer.token(), order);
    return OnlineEventApi.opened(source, payMongo, order);
  }

  private static ValidatableResponse order(long id) {
    return given().basePath("").get("/api/orders/" + id).then().statusCode(200);
  }

  private Map<String, Object> session(long order) throws SQLException {
    try (Connection c = source.getConnection()) {
      return OnlineFixtures.sessions(c, order).getLast();
    }
  }

  @Test
  @TestSecurity(
      user = "online-event",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-event")})
  void anEventWritesThePaymentOfTheOrderThatItsSessionIsFor() throws SQLException {
    var s = shop("online-event");
    var rosa = s.rosa();
    var session = opened(rosa, rosa.thousand());

    var answer = session.paid(AT, 100_000);
    answer.then().statusCode(200).header("Cache-Control", "no-store");
    assertEquals("{}", answer.asString());

    order(rosa.thousand())
        .body("paymentStatus", is("paid"))
        .body("amountDue", is(0.0f))
        .body("payments", hasSize(1))
        .body("payments[0].resellerId", is((int) rosa.id()))
        .body("payments[0].amount", is(1000.0f))
        .body("payments[0].method", is("other"))
        .body("payments[0].reference", is(Sessions.paymentOf(session.session())))
        .body("payments[0].note", is(""))
        .body("payments[0].paidOn", is("2027-01-01"))
        .body("payments[0].recordedAt", is("2026-12-31T16:30:00Z"))
        .body("payments[0].recordedByRole", is("owner"))
        .body("payments[0].online", is(true))
        .body("payments[0].onlineChannel", is("qrph"))
        .body("payments[0].unapplied", is(0.0f))
        .body("payments[0].voided", nullValue())
        .body("payments[0].allocations", hasSize(1))
        .body("payments[0].allocations[0].orderId", is((int) rosa.thousand()))
        .body("payments[0].allocations[0].amount", is(1000.0f))
        .body("payments[0].allocations[0].counted", is(true))
        .body("payments[0].allocations[0].byName", nullValue());
    given()
        .basePath("")
        .get("/api/order/" + rosa.token() + "/orders/" + rosa.thousand())
        .then()
        .statusCode(200)
        .body("paid", is(true));
    assertEquals(
        OnlineApi.notOffered(false), OnlineApi.offer(rosa.token(), rosa.thousand()).asString());

    var stored = session(rosa.thousand());
    assertEquals("paid", stored.get("state"));
    assertEquals("qrph", stored.get("channel"));
    assertEquals(AT, AuditRows.instant(stored.get("closed_at")));
    try (Connection c = source.getConnection()) {
      var payment =
          TestSql.one(c, "SELECT * FROM payment WHERE tenant_id = ?", s.tenant());
      assertEquals(payment.get("id"), stored.get("payment_id"));
      assertEquals(payment.get("idempotency_key"), stored.get("request_key"));
      assertEquals(s.owner(c), payment.get("actor_user_id"));
    }
  }

  /** PayMongo's pages show both shapes, and which one it sends is unproven (6.3). */
  @Test
  @TestSecurity(
      user = "online-event-flat",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-event-flat")})
  void theOtherShapeOfTheEventDoesTheSame() throws SQLException {
    var s = shop("online-event-flat");
    var rosa = s.rosa();
    var session = opened(rosa, rosa.placed());
    session.tells(AT, Sessions.flat(Sessions.PAID, session.pays(20_000))).then().statusCode(200);
    order(rosa.placed())
        .body("paymentStatus", is("paid"))
        .body("payments", hasSize(1))
        .body("payments[0].reference", is(Sessions.paymentOf(session.session())))
        .body("payments[0].online", is(true))
        .body("payments[0].onlineChannel", is("qrph"));
  }

  // T26
  @Test
  @TestSecurity(
      user = "online-event-odd",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-event-odd")})
  void aChannelOrAnIdOfAnotherFormIsDroppedAndThePaymentIsWritten() throws SQLException {
    var s = shop("online-event-odd");
    var rosa = s.rosa();
    Map<Long, String> sources = new LinkedHashMap<>();
    sources.put(rosa.thousand(), null);
    sources.put(rosa.fiveHundred(), "{\"type\":\"<b>x</b>\"}");
    sources.put(rosa.threeHundred(), "{\"type\":\"" + "q".repeat(21) + "\"}");
    for (var each : sources.entrySet()) {
      var session = opened(rosa, each.getKey());
      String odd =
          Sessions.payment("\"<b>pay</b>\"", "\"paid\"", "30000", "\"PHP\"", each.getValue());
      session
          .tells(AT, Sessions.envelope(Sessions.PAID, session.holds(odd)))
          .then()
          .statusCode(200);
      order(each.getKey())
          .body("payments", hasSize(1))
          .body("payments[0].amount", is(300.0f))
          .body("payments[0].reference", is(""))
          .body("payments[0].online", is(true))
          .body("payments[0].onlineChannel", nullValue());
    }
  }

  @Test
  @TestSecurity(
      user = "online-event-hand",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-event-hand")})
  void aPaymentRecordedByHandIsNotOnline() throws SQLException {
    var s = shop("online-event-hand");
    long hand =
        PaymentApi.recorded(
            s.rosa().id(), "500", PaymentApi.line(s.rosa().fiveHundred(), "500"));
    opened(s.rosa(), s.rosa().thousand()).paid(AT, 100_000).then().statusCode(200);
    PaymentApi.page(s.rosa().id(), "")
        .then()
        .statusCode(200)
        .body("items.online", is(List.of(true, false)))
        .body("items[1].id", is((int) hand))
        .body("items[1].onlineChannel", nullValue());
  }

  // B-W3, T6
  @Test
  @TestSecurity(
      user = "online-event-again",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-event-again")})
  void theSameEventAgainWritesNothing() throws SQLException {
    var s = shop("online-event-again");
    var rosa = s.rosa();
    var session = opened(rosa, rosa.thousand());
    session.paid(AT, 100_000).then().statusCode(200);
    var payments = payments(s);
    var stored = session(rosa.thousand());
    for (int hours : List.of(0, 1, 24 * 400)) {
      clock.pin(AT.plusSeconds(hours * 3600L));
      session.paid(AT, 100_000).then().statusCode(200);
      session.paid(AT.plusSeconds(hours * 3600L), 100_000).then().statusCode(200);
      assertEquals(payments, payments(s));
      assertEquals(stored, session(rosa.thousand()));
    }
  }

  // B-W3, T20
  @Test
  @TestSecurity(
      user = "online-event-test",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-event-test")})
  void aTestPaymentPaysItsSessionAndWritesNoMoney() throws SQLException {
    var s = shop("online-event-test", OnlineApi.testKey('w'));
    var rosa = s.rosa();
    order(rosa.thousand()).body("onlinePayment", nullValue());
    var session = opened(rosa, rosa.thousand());
    order(rosa.thousand())
        .body("onlinePayment.state", is("open"))
        .body("onlinePayment.size()", is(3))
        .body("onlinePayment.amount", is(1000.0f))
        .body("onlinePayment.startedAt", is("2026-12-31T16:30:00Z"));

    for (int time = 1; time <= 2; time++) {
      session.paid(AT, 100_000).then().statusCode(200);
      assertEquals(List.of(), payments(s));
      var stored = session(rosa.thousand());
      assertEquals("paid", stored.get("state"));
      assertEquals("qrph", stored.get("channel"));
      order(rosa.thousand())
          .body("paymentStatus", is("unpaid"))
          .body("payments", hasSize(0))
          .body("onlinePayment.state", is("test_paid"))
          .body("onlinePayment.amount", is(1000.0f))
          .body("onlinePayment.startedAt", is("2026-12-31T16:30:00Z"));
      assertEquals(
          OnlineApi.offered("1000.00", true, false),
          OnlineApi.offer(rosa.token(), rosa.thousand()).asString());
    }
  }

  @Test
  @TestSecurity(
      user = "online-event-owner",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-event-owner")})
  void anOrderWhoseSessionBroughtItsPaymentAwaitsNone() throws SQLException {
    var s = shop("online-event-owner");
    var rosa = s.rosa();
    var session = opened(rosa, rosa.placed());
    PaymentApi.confirm(rosa.placed())
        .then()
        .statusCode(200)
        .body("onlinePayment.state", is("open"))
        .body("onlinePayment.amount", is(200.0f));
    session.paid(AT, 20_000).then().statusCode(200);
    order(rosa.placed()).body("onlinePayment", nullValue()).body("payments[0].online", is(true));
    order(s.ben().placed()).body("onlinePayment", nullValue());
  }

  /** Or "nothing was recorded" would stand for ever beside the payment that was (T20). */
  @Test
  @TestSecurity(
      user = "online-event-later",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-event-later")})
  void aTestPaymentIsNoLongerShownOnceItsOrderHasALaterSession() throws SQLException {
    var rosa = shop("online-event-later", OnlineApi.testKey('w')).rosa();
    for (long order : List.of(rosa.thousand(), rosa.fiveHundred())) {
      opened(rosa, order).paid(AT, 100_000).then().statusCode(200);
      order(order).body("onlinePayment.state", is("test_paid"));
    }
    OnlineApi.connect(OnlineApi.liveKey('w')).then().statusCode(200);

    var paid = opened(rosa, rosa.thousand());
    order(rosa.thousand()).body("onlinePayment.state", is("open"));
    paid.paid(AT, 100_000).then().statusCode(200);
    order(rosa.thousand())
        .body("paymentStatus", is("paid"))
        .body("payments[0].online", is(true))
        .body("onlinePayment", nullValue());

    payMongo.has(opened(rosa, rosa.fiveHundred()).session(), "\"expired\"");
    clock.pin(AT.plusSeconds(60));
    OnlineApi.checkAsMember(rosa.fiveHundred())
        .then()
        .statusCode(200)
        .body("paymentStatus", is("unpaid"))
        .body("onlinePayment", nullValue());
  }
}
