package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.PaymentApi.line;
import static ph.com.ridgewell.county.api.PaymentApi.payment;
import static ph.com.ridgewell.county.api.PaymentApi.with;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** Recording what a reseller paid (plan PI16, PR A). */
@QuarkusTest
class PaymentApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @BeforeEach
  void onTheShopsDay() {
    clock.pin(manila(PaymentShop.TODAY + "T15:00:00"));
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

  // A-P1
  @Test
  @TestSecurity(
      user = "payment-staff",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-staff")})
  void staffRecordWhatCameForAnOrderAndNothingTheServerSaysIsTakenFromThem()
      throws SQLException {
    var s = shop("payment-staff-owner");
    try (Connection c = source.getConnection()) {
      long staff = TestOwners.addStaff(c, s.tenant(), "payment-staff");
      TestSql.execute(c, "UPDATE app_user SET display_name = 'Nena' WHERE id = ?", staff);
    }
    long order = s.rosa().thousand();
    var sent = payment("400.00", line(order, "400.00"));
    sent.put("id", "1");
    sent.put("resellerId", "1");
    sent.put("recordedAt", "\"2020-01-01T00:00:00Z\"");
    sent.put("recordedByName", "\"Somebody\"");
    sent.put("unapplied", "400");
    sent.put("voided", "{\"reason\":\"Never\"}");
    sent.put("online", "true");
    sent.put("onlineChannel", "\"qrph\"");
    PaymentApi.record(s.rosa().id(), with(sent, "paidOn", "\"2026-12-30\""))
        .then()
        .statusCode(201)
        .body("size()", is(15))
        .body("id", greaterThan(1))
        .body("resellerId", is((int) s.rosa().id()))
        .body("amount", is(400.0f))
        .body("method", is("gcash"))
        .body("reference", is("GC-7781"))
        .body("note", is("Sent by her sister"))
        .body("paidOn", is("2026-12-30"))
        .body("recordedAt", is("2026-12-31T07:00:00Z"))
        .body("recordedByName", is("Nena"))
        .body("recordedByRole", is("staff"))
        .body("unapplied", is(0.0f))
        .body("allocations.size()", is(1))
        .body("allocations[0].size()", is(7))
        .body("allocations[0].orderId", is((int) order))
        .body("allocations[0].orderNumber", is(1))
        .body("allocations[0].amount", is(400.0f))
        .body("allocations[0].counted", is(true))
        .body("allocations[0].at", is("2026-12-31T07:00:00Z"))
        .body("allocations[0].byName", nullValue())
        .body("allocations[0].byRole", nullValue())
        .body("voided", nullValue())
        .body("online", is(false))
        .body("onlineChannel", nullValue());
    PaymentApi.recorded(s.rosa().id(), "600", line(order, "600"));
  }

  // A-P1, PD4: an order may be paid before it is delivered.
  @Test
  @TestSecurity(
      user = "payment-before",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-before")})
  void anOrderTakesAPaymentBeforeItIsDelivered() throws SQLException {
    var s = shop("payment-before");
    long order = s.rosa().placed();
    PaymentApi.recorded(s.rosa().id(), "50", line(order, "50"));
    PaymentApi.confirm(order).then().statusCode(200);
    PaymentApi.record(s.rosa().id(), payment("150", line(order, "150")))
        .then()
        .statusCode(201)
        .body("recordedByRole", is("owner"))
        .body("allocations.orderNumber", contains(4));
  }

  private long order(PaymentShop s, long number, String status, String packs)
      throws SQLException {
    try (Connection c = source.getConnection()) {
      return PaymentShop.order(
          c, s.tenant(), s.ham(), s.rosa().id(), number, status, "2026-12-27", packs);
    }
  }

  private List<Object> stored(PaymentShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PaymentApi.stored(c, s.tenant());
    }
  }

  // A-P3, T3
  @Test
  @TestSecurity(
      user = "payment-other-reseller",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-other-reseller")})
  void anOrderOfAnotherResellerOfTheBusinessIsRefusedOnItsLine() throws SQLException {
    var s = shop("payment-other-reseller");
    long mine = s.rosa().thousand();
    long bens = s.ben().thousand();
    for (var sent :
        Map.of(
                "allocations[0].orderId", payment("100", line(bens, "100")),
                "allocations[1].orderId",
                    payment("200", line(mine, "100"), line(bens, "100")))
            .entrySet())
      PaymentApi.record(s.rosa().id(), sent.getValue())
          .then()
          .statusCode(422)
          .body("errors", is(Map.of(sent.getKey(), "This order is of another reseller")));
    assertEquals(List.of(), stored(s));
    PaymentApi.recorded(s.ben().id(), "100", line(bens, "100"));
  }

  private static void conflict(Response response, String detail) {
    response
        .then()
        .statusCode(409)
        .contentType("application/problem+json")
        .body("detail", is(detail))
        .body("errors.size()", is(0));
  }

  // A-P3, T7
  @Test
  @TestSecurity(
      user = "payment-too-much",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-too-much")})
  void aCancelledOrderTakesNoPaymentAndNoOrderMoreThanItOwes() throws SQLException {
    var s = shop("payment-too-much");
    long rosa = s.rosa().id();
    long good = s.rosa().fiveHundred();
    long cancelled = order(s, 11, "cancelled", "10");
    long order = order(s, 12, "delivered", "10");
    PaymentApi.recorded(rosa, "700", line(order, "700"));
    var before = stored(s);
    conflict(
        PaymentApi.record(rosa, payment("600", line(good, "500"), line(cancelled, "100"))),
        "Order 11 is cancelled");
    conflict(
        PaymentApi.record(rosa, payment("900", line(good, "500"), line(order, "300.01"))),
        "Order 12 has 300.00 left to pay");
    assertEquals(before, stored(s));
    PaymentApi.recorded(rosa, "800", line(good, "500"), line(order, "300"));
    conflict(
        PaymentApi.record(rosa, payment("1", line(order, "0.01"))),
        "Order 12 has 0.00 left to pay");
  }

  private static void replayed(Response again, Response first) {
    again.then().statusCode(200);
    assertEquals(first.jsonPath().getMap("$"), again.jsonPath().getMap("$"));
  }

  // A-K1, T5
  @Test
  @TestSecurity(
      user = "payment-again",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-again")})
  void aPaymentSentAgainIsTheOneThatWasRecordedAndAKeyIsOfNoOther() throws SQLException {
    var s = shop("payment-again");
    long rosa = s.rosa().id();
    String one = line(s.rosa().thousand(), "300");
    String two = line(s.rosa().fiveHundred(), "100");
    var sent = payment("400", one, two);
    var first = PaymentApi.record(rosa, sent);
    first.then().statusCode(201);
    var before = stored(s);
    replayed(PaymentApi.record(rosa, sent), first);
    replayed(PaymentApi.record(rosa, with(sent, "amount", "400.00")), first);
    replayed(PaymentApi.record(rosa, with(sent, "reference", "\"  GC-7781 \"")), first);
    replayed(PaymentApi.record(rosa, with(sent, "note", "\"Another note\"")), first);
    replayed(
        PaymentApi.record(rosa, with(sent, "allocations", "[" + two + "," + one + "]")), first);

    Map<String, String> others = new LinkedHashMap<>();
    others.put("amount", "401");
    others.put("method", "\"maya\"");
    others.put("reference", "\"GC-7782\"");
    others.put("paidOn", "\"2026-12-30\"");
    others.put("allocations", "[" + one + "]");
    for (var other : others.entrySet())
      conflict(
          PaymentApi.record(rosa, with(sent, other.getKey(), other.getValue())),
          "Idempotency key already used");
    conflict(
        PaymentApi.record(
            rosa,
            with(
                sent,
                "allocations",
                "[" + line(s.rosa().thousand(), "299") + "," + two + "]")),
        "Idempotency key already used");
    conflict(
        PaymentApi.record(s.ben().id(), with(sent, "allocations", "[]")),
        "Idempotency key already used");
    assertEquals(before, stored(s));
  }

  // A-K1: a replay says what was recorded, whatever became of the order since.
  @Test
  @TestSecurity(
      user = "payment-again-later",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-again-later")})
  void aPaymentIsFoundAgainOnceItsOrderIsPaidAndItsDayIsLongAgo() throws SQLException {
    var s = shop("payment-again-later");
    var sent = payment("1000", line(s.rosa().thousand(), "1000"));
    var first = PaymentApi.record(s.rosa().id(), sent);
    first.then().statusCode(201);
    clock.pin(manila("2028-01-10T09:00:00"));
    replayed(PaymentApi.record(s.rosa().id(), sent), first);
  }

  // T5: what credit put on an order later is no part of what the request brought it.
  @Test
  @TestSecurity(
      user = "payment-again-credit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-again-credit")})
  void aPaymentIsFoundAgainOnceWhatWasLeftOfItIsUsed() throws SQLException {
    var s = shop("payment-again-credit");
    long rosa = s.rosa().id();
    var sent = payment("500", line(s.rosa().thousand(), "100"));
    long payment =
        PaymentApi.record(rosa, sent).then().statusCode(201).extract().jsonPath().getLong("id");
    try (Connection c = source.getConnection()) {
      var key = java.util.UUID.randomUUID();
      PaymentFixtures.credited(c, s, payment, s.rosa().thousand(), "250", key);
      PaymentFixtures.credited(c, s, payment, s.rosa().fiveHundred(), "150", key);
    }
    var before = stored(s);
    PaymentApi.record(rosa, sent)
        .then()
        .statusCode(200)
        .body("id", is((int) payment))
        .body("unapplied", is(0.0f))
        .body("allocations.amount", contains(100.0f, 250.0f, 150.0f));
    conflict(
        PaymentApi.record(
            rosa, with(sent, "allocations", "[" + line(s.rosa().thousand(), "350") + "]")),
        "Idempotency key already used");
    assertEquals(before, stored(s));
  }

  // A-P5, T22: what is owed is asked by nothing that moves an order.
  @Test
  @TestSecurity(
      user = "payment-gates-nothing",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-gates-nothing")})
  void anOrderIsConfirmedDeliveredAndCancelledWhateverIsPaidOfIt() throws SQLException {
    var s = shop("payment-gates-nothing");
    long number = 20;
    for (String paid : List.of("0", "120", "200")) {
      long delivered = order(s, number++, "placed", "2");
      long cancelled = order(s, number++, "placed", "2");
      if (!paid.equals("0"))
        PaymentApi.recorded(
            s.rosa().id(),
            paid + "0",
            line(delivered, paid),
            line(cancelled, paid));
      PaymentApi.confirm(delivered).then().statusCode(200).body("status", is("confirmed"));
      PaymentApi.deliver(delivered).then().statusCode(200).body("status", is("delivered"));
      PaymentApi.cancel(cancelled).then().statusCode(200).body("status", is("cancelled"));
    }
  }

  // A-N1, T15
  @Test
  @TestSecurity(
      user = "payment-headers",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-headers")})
  void noAnswerOfAPaymentIsKeptOrNamedToAnotherSite() throws SQLException {
    var s = shop("payment-headers");
    long rosa = s.rosa().id();
    long id = PaymentApi.recorded(rosa, "100");
    for (Response answer :
        List.of(
            PaymentApi.record(rosa, payment("100")),
            PaymentApi.record(rosa, payment("0")),
            PaymentApi.page(rosa, ""),
            PaymentApi.receivable(rosa),
            PaymentApi.voided(id, "\"Typed twice\""),
            PaymentApi.voided(Long.MAX_VALUE, "\"Typed twice\"")))
      answer
          .then()
          .header("Cache-Control", is("no-store"))
          .header("Referrer-Policy", is("no-referrer"));
  }
}
