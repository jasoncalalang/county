package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static ph.com.ridgewell.county.semaphore.FakeSemaphore.key;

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
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.semaphore.FakeSemaphore;

/** Which texts are made, and of what (plan PI19, C-Q1, T5; ADR 0028, 11). */
@QuarkusTest
class SmsQueueApiTest {
  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");
  private static final Instant NIGHT = TestClock.manila(PaymentShop.TODAY + "T21:30:00");
  private static final Instant MORNING = TestClock.manila("2027-01-01T07:00:00");

  FakeSemaphore semaphore;
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @BeforeEach
  void onTheShopsDay() {
    semaphore.reset();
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

  private List<Map<String, Object>> texts(PaymentShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return SmsFixtures.messages(c, s.tenant());
    }
  }

  private static void waits(
      Map<String, Object> text, String kind, long reseller, long order, Instant at, Instant due) {
    assertEquals(kind, text.get("kind"));
    assertEquals(reseller, text.get("reseller_id"));
    assertEquals(order, text.get("order_id"));
    assertEquals("pending", text.get("state"));
    assertEquals(at, AuditRows.instant(text.get("at")));
    assertEquals(due, AuditRows.instant(text.get("not_before")));
    for (String later : List.of("reason", "claimed_at", "provider_ref"))
      assertNull(text.get(later), later);
  }

  @Test
  @TestSecurity(
      user = "sms-queue",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-queue")})
  void aConfirmAndACancelOfTheBusinessEachMakeOneText() throws SQLException {
    var s = shop("sms-queue");
    SmsApi.connect(key('q')).then().statusCode(200);
    SmsApi.start(s.rosa().id()).then().statusCode(200);
    long order = s.rosa().placed();

    PaymentApi.confirm(order).then().statusCode(200);
    PaymentApi.confirm(order).then().statusCode(409);
    assertEquals(1, texts(s).size());
    waits(texts(s).getFirst(), "confirmed", s.rosa().id(), order, AT, AT);

    clock.pin(NIGHT);
    PaymentApi.cancel(order).then().statusCode(200);
    PaymentApi.cancel(order).then().statusCode(409);
    assertEquals(2, texts(s).size());
    waits(texts(s).getLast(), "cancelled", s.rosa().id(), order, NIGHT, MORNING);

    assertEquals(1, semaphore.calls().size(), "nobody is texted by the request itself");
  }

  @Test
  @TestSecurity(
      user = "sms-queue-none",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-queue-none")})
  void nothingThatAResellerDoesMakesATextAndNoDeliveryDoes() throws SQLException {
    var s = shop("sms-queue-none");
    SmsApi.connect(key('q')).then().statusCode(200);
    SmsApi.start(s.rosa().id()).then().statusCode(200);

    long order = NotificationApi.placed(s.rosa().token(), s.ham());
    PaymentApi.cancelByLink(s.rosa().token(), order).then().statusCode(200);
    assertEquals(List.of(), texts(s));

    PaymentApi.confirm(s.rosa().placed()).then().statusCode(200);
    PaymentApi.deliver(s.rosa().placed()).then().statusCode(200);
    assertEquals(List.of("confirmed"), texts(s).stream().map(t -> t.get("kind")).toList());
  }

  @Test
  @TestSecurity(
      user = "sms-queue-off",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-queue-off")})
  void aResellerWhoIsOffGetsNoneAndNeitherDoesOneOfABusinessThatIsNotConnected()
      throws SQLException {
    var s = shop("sms-queue-off");
    SmsApi.start(s.rosa().id()).then().statusCode(200);
    PaymentApi.confirm(s.rosa().placed()).then().statusCode(200);
    assertEquals(List.of(), texts(s), "not connected yet");

    SmsApi.connect(key('q')).then().statusCode(200);
    PaymentApi.confirm(s.ben().placed()).then().statusCode(200);
    PaymentApi.cancel(s.ben().placed()).then().statusCode(200);
    assertEquals(List.of(), texts(s), "Ben is off");

    SmsApi.disconnect().then().statusCode(200);
    PaymentApi.cancel(s.rosa().placed()).then().statusCode(200);
    assertEquals(List.of(), texts(s), "disconnected");
  }
}
