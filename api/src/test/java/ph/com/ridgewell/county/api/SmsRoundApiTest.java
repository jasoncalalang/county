package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.semaphore.FakeSemaphore.SEND;
import static ph.com.ridgewell.county.semaphore.FakeSemaphore.key;
import static ph.com.ridgewell.county.semaphore.FakeSemaphore.message;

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
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.persistence.SmsConnections;
import ph.com.ridgewell.county.persistence.SmsRound;
import ph.com.ridgewell.county.semaphore.FakeSemaphore;

/** What a round sends, to whom and how often (plan PI19, C-O1 to C-O5). */
@QuarkusTest
class SmsRoundApiTest {
  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");

  private static final String CONFIRMED =
      "Order 4 from Rosa Meats is confirmed for delivery on Sat, Jan 2. Total P200.00.";
  private static final String CANCELLED = "Order 4 from Rosa Meats was cancelled by the supplier.";

  FakeSemaphore semaphore;
  @Inject AgroalDataSource source;
  @Inject TestClock clock;
  @Inject SmsConnections connections;
  @Inject SmsRound round;

  @BeforeEach
  void onTheShopsDay() throws SQLException {
    SmsFixtures.nothingLeft(source);
    semaphore.reset();
    clock.pin(AT);
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private PaymentShop shop(String owner) throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = PaymentShop.make(c, owner);
      TestSql.execute(c, "UPDATE business SET name = 'Rosa Meats' WHERE id = ?", s.tenant());
      return s;
    }
  }

  private List<Map<String, Object>> stored(PaymentShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return SmsFixtures.messages(c, s.tenant());
    }
  }

  /** What Semaphore was asked to send since the last reset, each as the fields of its form. */
  private List<Map<String, String>> sent() {
    return semaphore.texts().stream().map(FakeSemaphore.Call::form).toList();
  }

  // C-O1: from the switch to the text.
  @Test
  @TestSecurity(
      user = "sms-round",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-round")})
  void aResellerIsTextedOnceThatTheirOrderIsConfirmedAndOnceThatItIsCancelled()
      throws SQLException {
    var s = shop("sms-round");
    SmsApi.connect(key('r'), "ROSA").then().statusCode(200);
    SmsApi.start(s.rosa().id()).then().statusCode(200);
    PaymentApi.confirm(s.rosa().placed()).then().statusCode(200);
    assertEquals(List.of(), sent());
    semaphore.answers(SEND, 200, "[" + message(771, "Pending") + "]");

    assertEquals(0, round.run());

    var confirmed =
        Map.of(
            "apikey", key('r'), "number", "639171234567", "message", CONFIRMED, "sendername",
            "ROSA");
    assertEquals(List.of(confirmed), sent());
    var text = stored(s).getFirst();
    assertEquals("sent", text.get("state"));
    assertEquals(AT, AuditRows.instant(text.get("claimed_at")));
    assertEquals("771", text.get("provider_ref"));

    assertEquals(0, round.run());
    assertEquals(List.of(confirmed), sent());

    SmsApi.connect(key('s')).then().statusCode(200);
    PaymentApi.cancel(s.rosa().placed()).then().statusCode(200);
    assertEquals(0, round.run());
    assertEquals(
        List.of(
            confirmed,
            Map.of("apikey", key('s'), "number", "639171234567", "message", CANCELLED)),
        sent());
    assertEquals(List.of("sent", "sent"), stored(s).stream().map(t -> t.get("state")).toList());
  }

  /** Rosa's business texts her, and her order was confirmed then: a text waits. */
  private PaymentShop waiting(Instant at) throws SQLException {
    var s = texting();
    confirmed(s, at);
    return s;
  }

  /** A business that is connected and texts Rosa. */
  private PaymentShop texting() throws SQLException {
    String owner = "sms-round-" + UUID.randomUUID();
    var s = shop(owner);
    connections.connect(owner, new Secret(key('w')), null);
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE reseller SET sms = true WHERE id = ?", s.rosa().id());
    }
    return s;
  }

  /** Rosa's order is confirmed, and the text of it waits since then. */
  private void confirmed(PaymentShop s, Instant at) throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c, "UPDATE sales_order SET status = 'confirmed' WHERE id = ?", s.rosa().placed());
      SmsFixtures.waiting(c, s, s.rosa(), "confirmed", at);
    }
  }

  private List<String> words() {
    return sent().stream().map(form -> form.get("message")).toList();
  }

  // C-O2, T21: nobody is texted at night, whenever the text was due.
  @Test
  void aTextOfTheEveningWaitsUntilSevenInTheMorning() throws SQLException {
    var confirmed = TestClock.manila(PaymentShop.TODAY + "T21:30:00");
    waiting(confirmed);
    for (String closed :
        List.of(PaymentShop.TODAY + "T21:30:00", "2027-01-01T00:00:00", "2027-01-01T06:59:59")) {
      clock.pin(TestClock.manila(closed));
      assertEquals(0, round.run());
      assertEquals(List.of(), sent(), closed);
    }
    clock.pin(TestClock.manila("2027-01-01T07:00:00"));
    assertEquals(0, round.run());
    assertEquals(List.of(CONFIRMED), words());
  }

  // C-O2: what was due in the day and was not seen to in time.
  @Test
  void aTextOfTheDayThatNoRoundSawToWaitsForTheMorningToo() throws SQLException {
    var s = waiting(TestClock.manila(PaymentShop.TODAY + "T20:59:00"));
    clock.pin(TestClock.manila(PaymentShop.TODAY + "T21:00:00"));
    assertEquals(0, round.run());
    assertEquals(List.of(), sent());
    assertEquals("pending", stored(s).getFirst().get("state"));

    clock.pin(TestClock.manila("2027-01-01T07:00:00"));
    assertEquals(0, round.run());
    assertEquals(List.of(CONFIRMED), words());
  }
}
