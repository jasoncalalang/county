package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.NotificationFixtures.told;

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
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.paymongo.FakePayMongo;

/** What no member is told of (plan PI19, A-E7, T17). */
@QuarkusTest
class NotificationSilenceApiTest {
  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");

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
    payMongo.reset();
    clock.release();
  }

  private PaymentShop shop(String owner) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PaymentShop.make(c, owner);
    }
  }

  private long quote(PaymentShop s, long number) throws SQLException {
    try (Connection c = source.getConnection()) {
      return NotificationFixtures.sentQuote(c, s, s.rosa().id(), number);
    }
  }

  private static String report(PaymentShop s, UUID key) {
    return DiscrepancyFixtures.body(key, null, DiscrepancyFixtures.line(s.ham(), "1"));
  }

  private static void ok(Response... answers) {
    for (var answer : answers) assertEquals(2, answer.statusCode() / 100, answer.asString());
  }

  // ADR 0028, 1: nobody is told of what the business's own side did.
  @Test
  @TestSecurity(
      user = "notification-member",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "notification-member")})
  void whatAMemberDoesIsToldToNobody() throws SQLException {
    var s = shop("notification-member");
    var rosa = s.rosa();
    ok(
        PaymentApi.confirm(rosa.placed()),
        PaymentApi.deliver(rosa.placed()),
        PaymentApi.cancel(s.ben().placed()),
        DiscrepancyFixtures.fileAsOwner(rosa.thousand(), report(s, UUID.randomUUID())),
        PaymentApi.record(rosa.id(), PaymentApi.payment("100")),
        PaymentApi.credit(rosa.fiveHundred()));
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c,
          "INSERT INTO discrepancy_report(tenant_id,order_id,filed_by,filed_at,shortfall_total,"
              + "idempotency_key) VALUES (?,?,'reseller',now(),100,?)",
          s.tenant(),
          rosa.threeHundred(),
          UUID.randomUUID());
    }
    ok(DiscrepancyFixtures.resolveAsOwner(rosa.threeHundred(), "approve", "{}"));
    assertEquals(List.of(), told(source, s));
  }

  // T17
  @Test
  void aRequestSentAgainTellsNothingASecondTime() throws SQLException {
    var s = shop("notification-replay-" + UUID.randomUUID());
    String rosa = s.rosa().token();
    long quote = quote(s, 1);
    UUID placed = UUID.randomUUID();
    UUID accepted = UUID.randomUUID();
    UUID reported = UUID.randomUUID();
    long order = s.rosa().thousand();
    NotificationApi.place(rosa, s.ham(), "1", placed).then().statusCode(201);
    NotificationApi.accept(rosa, quote, accepted).then().statusCode(201);
    DiscrepancyFixtures.fileAsReseller(rosa, order, report(s, reported)).then().statusCode(201);
    PaymentApi.cancelByLink(rosa, s.rosa().placed()).then().statusCode(200);
    var before = told(source, s);

    NotificationApi.place(rosa, s.ham(), "1", placed).then().statusCode(200);
    NotificationApi.accept(rosa, quote, accepted).then().statusCode(200);
    NotificationApi.accept(rosa, quote, UUID.randomUUID()).then().statusCode(200);
    DiscrepancyFixtures.fileAsReseller(rosa, order, report(s, reported)).then().statusCode(200);
    PaymentApi.cancelByLink(rosa, s.rosa().placed()).then().statusCode(409);
    NotificationApi.decline(rosa, quote).then().statusCode(409);

    assertEquals(before, told(source, s));
  }

  @Test
  void whatIsRefusedIsToldToNobody() throws SQLException {
    var s = shop("notification-refused-" + UUID.randomUUID());
    long theirs = shop("notification-refused-" + UUID.randomUUID()).ham();
    String rosa = s.rosa().token();
    NotificationApi.place(rosa, s.ham(), "0", UUID.randomUUID()).then().statusCode(422);
    NotificationApi.place(rosa, theirs, "1", UUID.randomUUID()).then().statusCode(404);
    PaymentApi.cancelByLink(rosa, s.rosa().thousand()).then().statusCode(409);
    PaymentApi.cancelByLink(rosa, s.ben().placed()).then().statusCode(404);
    DiscrepancyFixtures.fileAsReseller(rosa, s.rosa().placed(), report(s, UUID.randomUUID()))
        .then()
        .statusCode(409);
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE reseller SET status = 'blocked' WHERE id = ?", s.rosa().id());
    }
    NotificationApi.place(rosa, s.ham(), "1", UUID.randomUUID()).then().statusCode(404);
    assertEquals(List.of(), told(source, s));
  }

  // ADR 0028, 1: what comes in test mode is no money.
  @Test
  @TestSecurity(
      user = "notification-test-mode",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "notification-test-mode")})
  void aPaymentInTestModeIsToldToNobody() throws SQLException {
    var s = shop("notification-test-mode");
    OnlineApi.connect(OnlineApi.testKey('n')).then().statusCode(200);
    OnlineApi.paidAt(s.rosa().token(), s.rosa().thousand());
    OnlineEventApi.opened(source, payMongo, s.rosa().thousand())
        .paid(AT, 100_000)
        .then()
        .statusCode(200);
    try (Connection c = source.getConnection()) {
      assertEquals(
          "paid", OnlineFixtures.sessions(c, s.rosa().thousand()).getLast().get("state"));
    }
    assertEquals(List.of(), told(source, s));
  }
}
