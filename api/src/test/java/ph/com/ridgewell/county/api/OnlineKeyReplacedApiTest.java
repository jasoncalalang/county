package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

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
import ph.com.ridgewell.county.CapturedLog;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.paymongo.FakePayMongo;
import ph.com.ridgewell.county.paymongo.Sessions;
import ph.com.ridgewell.county.persistence.OnlineLog;

/**
 * Pay on an order whose open session was made with a key that the business has since replaced (plan
 * PI17, B-P3f).
 */
@QuarkusTest
class OnlineKeyReplacedApiTest {
  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");
  private static final String MAKE = "POST /v2/checkout_sessions";
  private static final String NOT_NOW = "Online payment is not available right now";
  private static final String NO_ACCOUNT = "Online payment is not available";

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

  /** The thousand of Rosa's, open to be paid in a session made with this key. */
  private PaymentShop.Buyer opened(String subject, String key) throws SQLException {
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, subject);
    }
    OnlineApi.connect(key).then().statusCode(200);
    OnlineApi.paidAt(s.rosa().token(), s.rosa().thousand());
    return s.rosa();
  }

  private void replaced(String key) {
    OnlineApi.connect(key).then().statusCode(200);
    payMongo.forgetsItsCalls();
  }

  private List<Object> column(PaymentShop.Buyer buyer, String column) throws SQLException {
    try (Connection c = source.getConnection()) {
      return OnlineFixtures.sessions(c, buyer.thousand()).stream()
          .map(session -> session.get(column))
          .toList();
    }
  }

  private String session(PaymentShop.Buyer buyer) throws SQLException {
    return (String) column(buyer, "provider_id").getLast();
  }

  private static String expiry(String session) {
    return "POST /v1/checkout_sessions/" + session + "/expire";
  }

  private static String read(String session) {
    return "GET /v1/checkout_sessions/" + session;
  }

  private List<String> operations() {
    return payMongo.calls().stream().map(FakePayMongo.Call::operation).toList();
  }

  private static void refused(int status, String says, PaymentShop.Buyer buyer) {
    OnlineApi.pay(buyer.token(), buyer.thousand())
        .then()
        .statusCode(status)
        .body("detail", is(says));
  }

  // T29: a key made again is of the same account, which has the session still.
  @Test
  @TestSecurity(
      user = "online-key-again",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-key-again")})
  void aSessionOfTheKeyBeforeIsExpiredWithTheNewKeyAndAnotherMade() throws SQLException {
    var rosa = opened("online-key-again", OnlineApi.liveKey('a'));
    String session = session(rosa);
    replaced(OnlineApi.liveKey('b'));

    String address = OnlineApi.paidAt(rosa.token(), rosa.thousand());
    assertEquals(List.of(expiry(session), MAKE), operations());
    assertEquals(
        List.of(OnlineApi.liveKey('b'), OnlineApi.liveKey('b')),
        payMongo.calls().stream().map(FakePayMongo.Call::key).toList());
    assertEquals(List.of("expired", "open"), column(rosa, "state"));
    assertEquals(address, column(rosa, "checkout_url").getLast());
    var connections = column(rosa, "connection_id");
    assertNotEquals(connections.getFirst(), connections.getLast());
  }

  // T29
  @Test
  @TestSecurity(
      user = "online-key-paid",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-key-paid")})
  void aSessionOfTheKeyBeforeThatWasPaidIsRecordedAndNoOtherMade() throws SQLException {
    var rosa = opened("online-key-paid", OnlineApi.liveKey('a'));
    String session = session(rosa);
    payMongo.has(session, "\"active\"", Sessions.paid(session, 100_000));
    replaced(OnlineApi.liveKey('b'));

    refused(409, "This order was just paid", rosa);
    assertEquals(List.of(expiry(session), read(session)), operations());
    assertEquals(List.of("paid"), column(rosa, "state"));
    OnlineEventApi.opened(source, payMongo, rosa.thousand())
        .paid(AT, 100_000)
        .then()
        .statusCode(200);
    PaymentApi.page(rosa.id(), "")
        .then()
        .body("items", hasSize(1))
        .body("items[0].reference", is(Sessions.paymentOf(session)));
  }

  /** It can still be paid in the account it is of, and county cannot ask there (T24, T31). */
  @Test
  @TestSecurity(
      user = "online-key-foreign",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-key-foreign")})
  void aLiveSessionThatTheAccountDoesNotKnowIsNotGivenUp() throws SQLException {
    var rosa = opened("online-key-foreign", OnlineApi.liveKey('a'));
    replaced(OnlineApi.liveKey('b'));
    staysOpen(rosa);
  }

  /** Nor is one that was paid, when the same key is connected again and the read is at fault. */
  @Test
  @TestSecurity(
      user = "online-key-same",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-key-same")})
  void disconnectingAndConnectingAgainGivesNoLiveSessionUp() throws SQLException {
    var rosa = opened("online-key-same", OnlineApi.liveKey('a'));
    OnlineApi.disconnect().then().statusCode(200);
    payMongo.forgetsItsCalls();
    refused(409, NO_ACCOUNT, rosa);
    assertEquals(List.of(), operations());

    String session = session(rosa);
    payMongo.has(session, "\"active\"", Sessions.paid(session, 100_000));
    replaced(OnlineApi.liveKey('a'));
    staysOpen(rosa);
  }

  /** PayMongo knows nothing of the session; then the event of it comes (T17). */
  private void staysOpen(PaymentShop.Buyer rosa) throws SQLException {
    String session = session(rosa);
    payMongo.answers(expiry(session), 404, "{}");
    payMongo.answers(read(session), 404, "{}");
    try (var log = new CapturedLog(OnlineLog.class)) {
      refused(503, NOT_NOW, rosa);
      assertEquals(
          List.of(
              "WARN Online payments: session "
                  + column(rosa, "id").getLast()
                  + ", PayMongo's answer was UNKNOWN"),
          log.lines());
    }
    assertEquals(List.of(expiry(session)), operations());
    assertEquals(List.of("open"), column(rosa, "state"));

    var tells = OnlineEventApi.opened(source, payMongo, rosa.thousand());
    for (int delivery = 1; delivery <= 2; delivery++)
      tells.paid(AT, 100_000).then().statusCode(200);
    PaymentApi.page(rosa.id(), "").then().body("items", hasSize(1));
    assertEquals(List.of("paid"), column(rosa, "state"));
  }

  /** No money can come of it, so nobody is charged twice. */
  @Test
  @TestSecurity(
      user = "online-key-test",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-key-test")})
  void aTestSessionThatTheAccountDoesNotKnowIsGivenUp() throws SQLException {
    var rosa = opened("online-key-test", OnlineApi.testKey('a'));
    String session = session(rosa);
    replaced(OnlineApi.testKey('b'));
    payMongo.answers(expiry(session), 404, "{}");
    OnlineApi.paidAt(rosa.token(), rosa.thousand());
    assertEquals(List.of(expiry(session), MAKE), operations());
    assertEquals(List.of("abandoned", "open"), column(rosa, "state"));

    // The same when it is the read that does not know it.
    String second = session(rosa);
    replaced(OnlineApi.testKey('c'));
    payMongo.answers(expiry(second), 400, "{}");
    payMongo.answers(read(second), 404, "{}");
    OnlineApi.paidAt(rosa.token(), rosa.thousand());
    assertEquals(List.of(expiry(second), read(second), MAKE), operations());
    assertEquals(List.of("abandoned", "abandoned", "open"), column(rosa, "state"));
  }

  @Test
  @TestSecurity(
      user = "online-key-live",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-key-live")})
  void aTestSessionIsGivenUpOnceTheAccountTakesMoney() throws SQLException {
    var rosa = opened("online-key-live", OnlineApi.testKey('a'));
    replaced(OnlineApi.liveKey('a'));
    OnlineApi.paidAt(rosa.token(), rosa.thousand());
    assertEquals(List.of(MAKE), operations());
    assertEquals(List.of("abandoned", "open"), column(rosa, "state"));
  }

  /** A test key cannot ask of it, and it can still be paid. */
  @Test
  @TestSecurity(
      user = "online-key-back",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-key-back")})
  void aLiveSessionIsNotGivenUpForATestKey() throws SQLException {
    var rosa = opened("online-key-back", OnlineApi.liveKey('a'));
    replaced(OnlineApi.testKey('a'));
    refused(409, NO_ACCOUNT, rosa);
    PaymentApi.recorded(rosa.id(), "400", PaymentApi.line(rosa.thousand(), "400"));
    refused(409, NO_ACCOUNT, rosa);
    assertEquals(List.of(), operations());
    assertEquals(List.of("open"), column(rosa, "state"));
  }
}
