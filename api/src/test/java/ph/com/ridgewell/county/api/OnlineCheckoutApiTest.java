package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.path.json.JsonPath;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.paymongo.FakePayMongo;

/** A reseller presses Pay on their order (plan PI17, B-P1 and B-P3). */
@QuarkusTest
class OnlineCheckoutApiTest {
  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");
  private static final String MAKE = "POST /v2/checkout_sessions";

  FakePayMongo payMongo;
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @ConfigProperty(name = "county.public-url")
  String publicUrl;

  @BeforeEach
  void onTheShopsDay() {
    clock.pin(AT);
    payMongo.reset();
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  /** A business connected with a test key, and nothing called since. */
  private PaymentShop shop(String subject) throws SQLException {
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, subject);
    }
    OnlineApi.connect(OnlineApi.testKey('p')).then().statusCode(200);
    payMongo.reset();
    return s;
  }

  private List<Map<String, Object>> sessions(long order) throws SQLException {
    try (Connection c = source.getConnection()) {
      return OnlineFixtures.sessions(c, order);
    }
  }

  @Test
  @TestSecurity(
      user = "online-pay",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-pay")})
  void payMakesOneSessionForWhatTheOrderOwesAndHandsItsAddressOutAgain() throws SQLException {
    var s = shop("online-pay");
    var rosa = s.rosa();
    PaymentApi.recorded(rosa.id(), "400.55", PaymentApi.line(rosa.thousand(), "400.55"));

    var answer = OnlineApi.pay(rosa.token(), rosa.thousand());
    answer.then().statusCode(200).header("Cache-Control", "no-store").body("$", aMapWithSize(1));
    String address = answer.path("checkoutUrl");
    assertTrue(address.startsWith(FakePayMongo.CHECKOUT + "/cs_"), address);

    assertEquals(1, payMongo.calls().size(), payMongo.calls().toString());
    var call = payMongo.calls().getFirst();
    assertEquals(MAKE, call.operation());
    assertEquals(OnlineApi.testKey('p'), call.key());
    String back = publicUrl + "/order/payment-return";
    assertEquals(
        Map.of(
            "line_items",
                List.of(
                    Map.of("name", "Order 1", "amount", 59945, "currency", "PHP", "quantity", 1)),
            "payment_method_types", List.of("qrph"),
            "reference_number", "1",
            "send_email_receipt", false,
            "success_url", back,
            "cancel_url", back),
        new JsonPath(call.body()).getMap("data.attributes"),
        "what PayMongo is sent, and so that it has no name, mobile or link (T25)");
    assertFalse(call.body().contains(rosa.token()));

    var stored = sessions(rosa.thousand());
    assertEquals(1, stored.size());
    var session = stored.getFirst();
    assertEquals("open", session.get("state"));
    assertEquals("599.45", session.get("amount").toString());
    assertEquals(call.idempotencyKey(), session.get("request_key").toString());
    assertEquals(address, session.get("checkout_url"));
    assertTrue(address.endsWith("/" + session.get("provider_id")));
    assertEquals(AT, AuditRows.instant(session.get("created_at")));
    assertEquals(AT, AuditRows.instant(session.get("called_at")));
    assertEquals(
        OnlineApi.offered("599.45", true, true),
        OnlineApi.offer(rosa.token(), rosa.thousand()).asString());

    clock.pin(AT.plusSeconds(86_400));
    assertEquals(address, OnlineApi.paidAt(rosa.token(), rosa.thousand()));
    assertEquals(1, payMongo.calls().size());
    assertEquals(stored, sessions(rosa.thousand()));
  }

  /** Each order has a session of its own, whoever's it is. */
  @Test
  @TestSecurity(
      user = "online-pay-each",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-pay-each")})
  void anotherOrderHasASessionOfItsOwn() throws SQLException {
    var s = shop("online-pay-each");
    String first = OnlineApi.paidAt(s.rosa().token(), s.rosa().placed());
    String second = OnlineApi.paidAt(s.rosa().token(), s.rosa().fiveHundred());
    String bens = OnlineApi.paidAt(s.ben().token(), s.ben().placed());
    assertEquals(3, List.of(first, second, bens).stream().distinct().count());
    assertEquals(first, OnlineApi.paidAt(s.rosa().token(), s.rosa().placed()));
    assertEquals(3, payMongo.calls().size());
  }

  private List<String> operations() {
    return payMongo.calls().stream().map(FakePayMongo.Call::operation).toList();
  }

  /** The amounts PayMongo was asked to make a session for, in centavos. */
  private List<Integer> amounts() {
    return payMongo.calls().stream()
        .filter(call -> call.operation().equals(MAKE))
        .map(call -> new JsonPath(call.body()).getInt("data.attributes.line_items[0].amount"))
        .toList();
  }

  // B-P3a, T16
  @Test
  @TestSecurity(
      user = "online-pay-less",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-pay-less")})
  void anOrderThatOwesAnotherAmountHasItsSessionExpiredAndAnotherMade() throws SQLException {
    var rosa = shop("online-pay-less").rosa();
    String old = OnlineApi.paidAt(rosa.token(), rosa.thousand());
    PaymentApi.recorded(rosa.id(), "400", PaymentApi.line(rosa.thousand(), "400"));
    clock.pin(AT.plusSeconds(5));

    String address = OnlineApi.paidAt(rosa.token(), rosa.thousand());
    assertNotEquals(old, address);
    var stored = sessions(rosa.thousand());
    assertEquals(List.of("expired", "open"), stored.stream().map(s -> s.get("state")).toList());
    assertEquals(AT.plusSeconds(5), AuditRows.instant(stored.getFirst().get("closed_at")));
    assertEquals("600.00", stored.getLast().get("amount").toString());
    assertEquals(address, stored.getLast().get("checkout_url"));
    assertEquals(
        List.of(
            MAKE,
            "POST /v1/checkout_sessions/" + stored.getFirst().get("provider_id") + "/expire",
            MAKE),
        operations());
    assertEquals(OnlineApi.testKey('p'), payMongo.calls().get(1).key());
    assertEquals(List.of(100_000, 60_000), amounts());
    assertEquals(address, OnlineApi.paidAt(rosa.token(), rosa.thousand()));
    assertEquals(3, payMongo.calls().size());
  }

  // B-P3a: the request repeated is the same one, whatever the order owes by now.
  @Test
  @TestSecurity(
      user = "online-pay-lost-less",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-pay-lost-less")})
  void aLostAnswerIsAskedForAgainForTheOldAmountAndThatSessionIsExpired() throws SQLException {
    var rosa = shop("online-pay-lost-less").rosa();
    payMongo.losesItsAnswers();
    OnlineApi.pay(rosa.token(), rosa.thousand()).then().statusCode(503);
    payMongo.answersAgain();
    PaymentApi.recorded(rosa.id(), "400", PaymentApi.line(rosa.thousand(), "400"));
    clock.pin(AT.plusSeconds(31));

    String address = OnlineApi.paidAt(rosa.token(), rosa.thousand());
    assertEquals(List.of(100_000, 100_000, 60_000), amounts());
    var calls = payMongo.calls();
    assertEquals(4, calls.size());
    assertEquals(calls.get(0), calls.get(1));
    assertNotEquals(calls.get(0).idempotencyKey(), calls.get(3).idempotencyKey());
    var stored = sessions(rosa.thousand());
    assertEquals(List.of("expired", "open"), stored.stream().map(s -> s.get("state")).toList());
    assertEquals(address, stored.getLast().get("checkout_url"));
  }

  // T15: one press holds a worker for a few calls at most.
  @Test
  @TestSecurity(
      user = "online-pay-moving",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-pay-moving")})
  void aPressCallsPayMongoFourTimesAtMost() throws SQLException {
    var rosa = shop("online-pay-moving").rosa();
    payMongo.onceMade(
        () -> PaymentApi.recorded(rosa.id(), "1", PaymentApi.line(rosa.thousand(), "1")));
    OnlineApi.pay(rosa.token(), rosa.thousand())
        .then()
        .statusCode(409)
        .body("detail", containsString("is in progress"));
    assertEquals(List.of(100_000, 99_900), amounts());
    assertEquals(4, payMongo.calls().size());
  }
}
