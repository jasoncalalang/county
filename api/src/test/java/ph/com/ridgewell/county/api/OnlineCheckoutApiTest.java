package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.aMapWithSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

/** A reseller presses Pay on their order (plan PI17, B-P1). */
@QuarkusTest
class OnlineCheckoutApiTest {
  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");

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
    assertEquals("POST /v2/checkout_sessions", call.operation());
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
}
