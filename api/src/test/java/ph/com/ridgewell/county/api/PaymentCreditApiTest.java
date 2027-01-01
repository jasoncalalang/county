package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.PaymentApi.line;
import static ph.com.ridgewell.county.api.PaymentApi.payment;
import static ph.com.ridgewell.county.api.PaymentApi.receivable;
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
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** What is left of a reseller's payments, put on an order (plan PI16, PR C). */
@QuarkusTest
class PaymentCreditApiTest {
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

  private List<Object> stored(PaymentShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PaymentApi.stored(c, s.tenant());
    }
  }

  private static void conflict(Response response, String detail) {
    response
        .then()
        .statusCode(409)
        .contentType("application/problem+json")
        .body("detail", is(detail))
        .body("errors.size()", is(0));
  }

  /** Money that came on a day, for no order. */
  private static void deposit(long reseller, String amount, String paidOn) {
    PaymentApi.record(reseller, with(payment(amount), "paidOn", "\"" + paidOn + "\""))
        .then()
        .statusCode(201);
  }

  // C-C1
  @Test
  @TestSecurity(
      user = "credit-used",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "credit-used")})
  void anOrderTakesWhatItOwesFromTheMoneyThatCameFirstAndTheNextOneWhatIsLeft()
      throws SQLException {
    var s = shop("credit-used");
    long rosa = s.rosa().id();
    long order = s.rosa().fiveHundred();
    PaymentApi.recorded(rosa, "150", line(order, "150"));
    // Recorded first, but the money of the other came before it.
    deposit(rosa, "300", "2026-12-31");
    deposit(rosa, "200", "2026-12-30");

    clock.pin(manila(PaymentShop.TODAY + "T16:30:00"));
    PaymentApi.credit(order)
        .then()
        .statusCode(201)
        .body("id", is((int) order))
        .body("amountPaid", is(500.0f))
        .body("amountDue", is(0.0f))
        .body("paymentStatus", is("paid"))
        .body("paid", is(true))
        .body("paidAt", org.hamcrest.Matchers.nullValue())
        .body("payments.amount", contains(200.0f, 300.0f, 150.0f));
    PaymentApi.page(rosa, "")
        .then()
        .body("items.amount", contains(200.0f, 300.0f, 150.0f))
        .body("items[0].allocations.amount", contains(200.0f))
        .body("items[0].allocations.orderId", contains((int) order))
        .body("items[0].allocations.counted", contains(true))
        .body("items[0].allocations.at", contains("2026-12-31T08:30:00Z"))
        .body("items[0].unapplied", is(0.0f))
        .body("items[1].allocations.amount", contains(150.0f))
        .body("items[1].unapplied", is(150.0f));
    receivable(rosa).then().body("credit", is(150.0f)).body("owed", is(1300.0f));

    PaymentApi.recorded(rosa, "600", line(s.rosa().thousand(), "600"));
    PaymentApi.credit(s.rosa().thousand())
        .then()
        .statusCode(201)
        .body("amountPaid", is(750.0f))
        .body("amountDue", is(250.0f))
        .body("paymentStatus", is("part_paid"));
    receivable(rosa).then().body("credit", is(0.0f)).body("owed", is(550.0f));
  }

  // C-C1, PD4: the money of an order that is cancelled, on one that is not delivered yet.
  @Test
  @TestSecurity(
      user = "credit-cancelled",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "credit-cancelled")})
  void theMoneyOfACancelledOrderPaysAnotherAndOfTwoOfOneDayTheFirstRecordedGoesFirst()
      throws SQLException {
    var s = shop("credit-cancelled");
    long rosa = s.rosa().id();
    long next;
    try (Connection c = source.getConnection()) {
      next =
          PaymentShop.order(
              c, s.tenant(), s.ham(), rosa, 11, "placed", "2027-01-04", "3");
    }
    PaymentApi.recorded(rosa, "200", line(s.rosa().placed(), "200"));
    deposit(rosa, "200", PaymentShop.TODAY);
    // Ben's money is his own.
    deposit(s.ben().id(), "500", "2026-12-01");
    PaymentApi.cancel(s.rosa().placed()).then().statusCode(200);

    PaymentApi.credit(next).then().statusCode(201).body("amountDue", is(0.0f));
    PaymentApi.page(rosa, "")
        .then()
        .body("items[1].allocations.orderNumber", contains(4, 11))
        .body("items[1].allocations.amount", contains(200.0f, 200.0f))
        .body("items[1].allocations.counted", contains(false, true))
        .body("items[1].unapplied", is(0.0f))
        .body("items[0].allocations.amount", contains(100.0f))
        .body("items[0].unapplied", is(100.0f));
    receivable(rosa).then().body("credit", is(100.0f));
    receivable(s.ben().id()).then().body("credit", is(500.0f));
  }

  // C-C2, T7
  @Test
  @TestSecurity(
      user = "credit-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "credit-refused")})
  void creditIsPutOnNoOrderThatTakesNoneAndOnNoneWithoutCredit() throws SQLException {
    var s = shop("credit-refused");
    long rosa = s.rosa().id();
    // Of what Ben paid nothing is left, and a payment that is voided leaves nothing.
    PaymentApi.recorded(s.ben().id(), "300", line(s.ben().threeHundred(), "300"));
    long wrong = PaymentApi.recorded(s.ben().id(), "900");
    PaymentApi.voided(wrong, "\"Typed twice\"").then().statusCode(200);
    PaymentApi.recorded(rosa, "1500", line(s.rosa().thousand(), "1000"));
    PaymentApi.cancel(s.rosa().placed()).then().statusCode(200);
    io.restassured.RestAssured.given()
        .basePath("")
        .post("/api/orders/" + s.rosa().threeHundred() + "/mark-paid")
        .then()
        .statusCode(200);
    var before = stored(s);
    conflict(PaymentApi.credit(s.rosa().placed()), "Order 4 is cancelled");
    conflict(PaymentApi.credit(s.rosa().threeHundred()), "Order 3 is marked paid");
    conflict(PaymentApi.credit(s.rosa().thousand()), "Order 1 has nothing left to pay");
    conflict(PaymentApi.credit(s.ben().thousand()), "This reseller has no credit");
    assertEquals(before, stored(s));
    PaymentApi.credit(s.rosa().fiveHundred()).then().statusCode(201);
  }

  // C-I1, T14
  @Test
  @TestSecurity(
      user = "credit-key",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "credit-key")})
  void aUseOfCreditWithoutAGoodKeyIsRefusedOnTheKey() throws SQLException {
    var s = shop("credit-key");
    PaymentApi.recorded(s.rosa().id(), "300");
    var before = stored(s);
    Map<String, String> bad = new LinkedHashMap<>();
    bad.put("{}", "must not be null");
    bad.put("{\"idempotencyKey\":null}", "must not be null");
    bad.put("{\"idempotencyKey\":\"not-a-key-at-all\"}", "Enter a UUID");
    for (var each : bad.entrySet())
      PaymentApi.credit(s.rosa().thousand(), each.getKey())
          .then()
          .statusCode(422)
          .body("errors", is(Map.of("idempotencyKey", each.getValue())));
    assertEquals(before, stored(s));
    PaymentApi.credit(s.rosa().thousand()).then().statusCode(201);
  }

  // C-C3, T5
  @Test
  @TestSecurity(
      user = "credit-again",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "credit-again")})
  void aUseOfCreditSentAgainIsTheOneThatWasMadeAndAKeyIsOfNoOther() throws SQLException {
    var s = shop("credit-again");
    long rosa = s.rosa().id();
    long order = s.rosa().fiveHundred();
    String sent = PaymentApi.creditKey(UUID.randomUUID());
    deposit(rosa, "100", "2026-12-29");
    deposit(rosa, "200", "2026-12-30");
    PaymentApi.credit(order, sent).then().statusCode(201).body("amountPaid", is(300.0f));
    // More credit came since, and the order would take it.
    deposit(rosa, "700", PaymentShop.TODAY);
    deposit(s.ben().id(), "700", PaymentShop.TODAY);
    var before = stored(s);

    PaymentApi.credit(order, sent)
        .then()
        .statusCode(200)
        .body("id", is((int) order))
        .body("amountPaid", is(300.0f));
    conflict(PaymentApi.credit(s.rosa().thousand(), sent), "Idempotency key already used");
    conflict(PaymentApi.credit(s.ben().thousand(), sent), "Idempotency key already used");
    assertEquals(before, stored(s));

    PaymentApi.credit(order).then().statusCode(201).body("amountDue", is(0.0f));
    var paid = stored(s);
    PaymentApi.credit(order, sent).then().statusCode(200).body("amountDue", is(0.0f));
    assertEquals(paid, stored(s));
  }

  // C-C3: a repeat says how the order stands, whatever became of it since.
  @Test
  @TestSecurity(
      user = "credit-again-cancelled",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "credit-again-cancelled")})
  void aUseOfCreditIsFoundAgainOnceItsOrderIsCancelled() throws SQLException {
    var s = shop("credit-again-cancelled");
    long order = s.rosa().placed();
    String sent = PaymentApi.creditKey(UUID.randomUUID());
    PaymentApi.recorded(s.rosa().id(), "200");
    PaymentApi.credit(order, sent).then().statusCode(201);
    PaymentApi.cancel(order).then().statusCode(200);
    PaymentApi.credit(order, sent).then().statusCode(200).body("status", is("cancelled"));
    receivable(s.rosa().id()).then().body("credit", is(200.0f));
  }

  // C-C4, T6: what was used of a payment goes with it, and of one order both its lines.
  @Test
  @TestSecurity(
      user = "credit-voided",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "credit-voided")})
  void aVoidOfAPaymentWhoseCreditWasUsedLeavesItsOrderOwingAndNoCredit() throws SQLException {
    var s = shop("credit-voided");
    long rosa = s.rosa().id();
    long order = s.rosa().thousand();
    long payment = PaymentApi.recorded(rosa, "500", line(order, "100"));
    PaymentApi.credit(order)
        .then()
        .statusCode(201)
        .body("amountPaid", is(500.0f))
        .body("payments.id", contains((int) payment))
        .body("payments[0].allocations.orderId", contains((int) order, (int) order))
        .body("payments[0].allocations.amount", contains(100.0f, 400.0f))
        .body("payments[0].unapplied", is(0.0f));
    receivable(rosa).then().body("credit", is(0.0f)).body("owed", is(1300.0f));

    PaymentApi.voided(payment, "\"Typed twice\"")
        .then()
        .statusCode(200)
        .body("allocations.amount", contains(100.0f, 400.0f))
        .body("allocations.counted", contains(false, false))
        .body("unapplied", is(0.0f));
    receivable(rosa)
        .then()
        .body("credit", is(0.0f))
        .body("owed", is(1800.0f))
        .body("orders[0].amountPaid", is(0.0f));
    conflict(PaymentApi.credit(order), "This reseller has no credit");
  }

  // C-C5, T23: a staff member keeps the cash of an order and covers it with the reseller's credit.
  // A test signs in as one caller, here the owner, so Nena's line is planted with SQL. A staff member
  // who uses credit over the API is StaffWorkApiTest.aStaffMemberPutsTheCreditOfAResellerOnAnOrder.
  @Test
  @TestSecurity(
      user = "credit-who",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "credit-who")})
  void aUseOfCreditNamesWhoeverMadeItAndNotWhoRecordedThePayment() throws SQLException {
    var s = shop("credit-who");
    long rosa = s.rosa().id();
    long order = s.rosa().thousand();
    long payment = PaymentApi.recorded(rosa, "500", line(s.rosa().placed(), "200"));
    PaymentApi.cancel(s.rosa().placed()).then().statusCode(200);
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c, "UPDATE app_user SET display_name = 'Aling Cora' WHERE id = ?", s.owner(c));
      long staff = TestOwners.addStaff(c, s.tenant(), "credit-who-staff");
      TestSql.execute(c, "UPDATE app_user SET display_name = 'Nena' WHERE id = ?", staff);
      TestSql.execute(
          c,
          "INSERT INTO payment_allocation(tenant_id,reseller_id,payment_id,order_id,amount,"
              + "actor_user_id,at,credit_key) VALUES (?,?,?,?,400,?,'2026-12-31T07:30:00Z',?)",
          s.tenant(),
          rosa,
          payment,
          order,
          staff,
          UUID.randomUUID());
    }
    clock.pin(manila(PaymentShop.TODAY + "T16:30:00"));
    PaymentApi.credit(order).then().statusCode(201);

    namesWhoUsedIt(PaymentApi.page(rosa, ""), "items[0].");
    namesWhoUsedIt(
        io.restassured.RestAssured.given().basePath("").get("/api/orders/" + order),
        "payments[0].");
  }

  /** A payment of the owner's, with a line of its own, one by Nena and one by the owner since. */
  private static void namesWhoUsedIt(Response answer, String payment) {
    answer
        .then()
        .statusCode(200)
        .body(payment + "recordedByName", is("Aling Cora"))
        .body(payment + "recordedByRole", is("owner"))
        .body(payment + "allocations.amount", contains(200.0f, 400.0f, 100.0f))
        .body(
            payment + "allocations.byName",
            contains(nullValue(), is("Nena"), is("Aling Cora")))
        .body(payment + "allocations.byRole", contains(nullValue(), is("staff"), is("owner")))
        .body(
            payment + "allocations.at",
            contains("2026-12-31T07:00:00Z", "2026-12-31T07:30:00Z", "2026-12-31T08:30:00Z"));
  }

  // T15, as every answer of a payment
  @Test
  @TestSecurity(
      user = "credit-headers",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "credit-headers")})
  void noAnswerOfAUseOfCreditIsKeptOrNamedToAnotherSite() throws SQLException {
    var s = shop("credit-headers");
    PaymentApi.recorded(s.rosa().id(), "100");
    for (Response answer :
        List.of(PaymentApi.credit(s.rosa().thousand()), PaymentApi.credit(s.rosa().thousand())))
      answer
          .then()
          .header("Cache-Control", is("no-store"))
          .header("Referrer-Policy", is("no-referrer"));
  }
}
