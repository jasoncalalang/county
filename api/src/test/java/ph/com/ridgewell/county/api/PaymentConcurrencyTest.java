package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.PaymentApi.line;
import static ph.com.ridgewell.county.api.PaymentApi.payment;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.api.BlockedRequest.Held;

/**
 * Payments and uses of credit that meet each other, a void or a cancel at the same moment (plan
 * PI16, PR A and C).
 */
@QuarkusTest
class PaymentConcurrencyTest {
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

  private long payments(PaymentShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return (Long)
          TestSql.one(c, "SELECT count(*) AS n FROM payment WHERE tenant_id = ?", s.tenant())
              .get("n");
    }
  }

  private String status(long order) throws SQLException {
    try (Connection c = source.getConnection()) {
      return (String)
          TestSql.one(c, "SELECT status FROM sales_order WHERE id = ?", order).get("status");
    }
  }

  private static Held writing(String table, long... ids) {
    return holder -> {
      for (long id : ids)
        TestSql.one(holder, "SELECT id FROM " + table + " WHERE id = ? FOR UPDATE", id);
    };
  }

  private static List<Integer> statuses(List<Response> answers) {
    return answers.stream().map(Response::statusCode).sorted().toList();
  }

  // A-K2, T4
  @Test
  @TestSecurity(
      user = "payment-race-last",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-race-last")})
  void ofTwoPaymentsForTheLastOfAnOrderOneIsRecorded() throws Exception {
    var s = shop("payment-race-last");
    long order = s.rosa().threeHundred();
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            writing("reseller", s.rosa().id()),
            true,
            List.of(
                () -> PaymentApi.record(s.rosa().id(), payment("300", line(order, "300"))),
                () -> PaymentApi.record(s.rosa().id(), payment("300", line(order, "300")))));
    assertEquals(List.of(201, 409), statuses(answers));
    answers.stream()
        .filter(answer -> answer.statusCode() == 409)
        .forEach(answer -> answer.then().body("detail", is("Order 3 has 0.00 left to pay")));
    assertEquals(1, payments(s));
  }

  // A-K2, T5
  @Test
  @TestSecurity(
      user = "payment-race-key",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-race-key")})
  void aPaymentSentTwiceAtOnceIsRecordedOnce() throws Exception {
    var s = shop("payment-race-key");
    var sent = payment("300", line(s.rosa().threeHundred(), "300"));
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            writing("reseller", s.rosa().id()),
            true,
            List.of(
                () -> PaymentApi.record(s.rosa().id(), sent),
                () -> PaymentApi.record(s.rosa().id(), sent)));
    assertEquals(List.of(200, 201), statuses(answers));
    assertEquals(answers.get(0).jsonPath().getMap("$"), answers.get(1).jsonPath().getMap("$"));
    assertEquals(1, payments(s));
  }

  // A-K2, T5: each holds its own reseller, so only the unique key is between them.
  @Test
  @TestSecurity(
      user = "payment-race-two",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-race-two")})
  void oneKeyForTwoResellersAtOnceIsOnePayment() throws Exception {
    var s = shop("payment-race-two");
    var sent = payment("300");
    // The holder's payment under the key keeps both at the unique index, and is then gone.
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            holder ->
                TestSql.execute(
                    holder,
                    PaymentFixtures.PAYMENT,
                    s.rosa().id(),
                    "1",
                    "cash",
                    PaymentShop.TODAY,
                    java.util.UUID.fromString(sent.get("idempotencyKey").replace("\"", "")),
                    s.tenant()),
            false,
            List.of(
                () -> PaymentApi.record(s.rosa().id(), sent),
                () -> PaymentApi.record(s.ben().id(), sent)));
    assertEquals(List.of(201, 409), statuses(answers));
    assertEquals(1, payments(s));
  }

  // T13: the day a payment is judged by, and its time, are those after the wait.
  @Test
  @TestSecurity(
      user = "payment-midnight",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-midnight")})
  void aPaymentThatWaitedPastMidnightIsOfTheNewDay() throws Exception {
    var s = shop("payment-midnight");
    var after = manila("2027-01-01T00:00:05");
    var answer =
        BlockedRequest.whileLocked(
            source,
            clock,
            "SELECT id FROM reseller WHERE id = ? FOR UPDATE",
            s.rosa().id(),
            manila(PaymentShop.TODAY + "T23:59:55"),
            after,
            () ->
                PaymentApi.record(
                    s.rosa().id(),
                    PaymentApi.with(payment("100"), "paidOn", "\"2027-01-01\"")));
    answer
        .then()
        .statusCode(201)
        .body("paidOn", is("2027-01-01"))
        .body("recordedAt", is(after.toString()));
  }

  // A-K3, T6
  @Test
  @TestSecurity(
      user = "payment-cancel-first",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-cancel-first")})
  void aPaymentWaitsForACancelAndIsThenRefused() throws Exception {
    var s = shop("payment-cancel-first");
    long order = s.rosa().placed();
    var answer =
        BlockedRequest.whileHeld(
            source,
            holder ->
                TestSql.execute(
                    holder,
                    "UPDATE sales_order SET status = 'cancelled', cancelled_at = now() WHERE id"
                        + " = ?",
                    order),
            true,
            () -> PaymentApi.record(s.rosa().id(), payment("200", line(order, "200"))));
    answer.then().statusCode(409).body("detail", is("Order 4 is cancelled"));
    assertEquals(0, payments(s));
  }

  // A-K3, T6: a payment holds its order shared until it is written.
  @Test
  @TestSecurity(
      user = "payment-cancel-last",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-cancel-last")})
  void aCancelWaitsForAPaymentAndThePaymentStays() throws Exception {
    var s = shop("payment-cancel-last");
    long order = s.rosa().placed();
    var answer =
        BlockedRequest.whileHeld(
            source,
            holder -> {
              long payment =
                  PaymentFixtures.payment(
                      holder, s.tenant(), s.rosa().id(), "200", PaymentShop.TODAY);
              TestSql.one(holder, "SELECT id FROM sales_order WHERE id = ? FOR SHARE", order);
              PaymentFixtures.line(holder, s.tenant(), s.rosa().id(), payment, order, "200");
            },
            true,
            () -> given().basePath("").post("/api/orders/" + order + "/cancel"));
    answer.then().statusCode(200).body("status", is("cancelled"));
    assertEquals("cancelled", status(order));
    assertEquals(1, payments(s));
  }

  private static void creditIs(PaymentShop.Buyer buyer, float credit) {
    PaymentApi.receivable(buyer.id()).then().statusCode(200).body("credit", is(credit));
  }

  // A-K4, T6: a void and the reseller's own cancel take the reseller in turn, in either order.
  @Test
  @TestSecurity(
      user = "payment-void-cancel",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-void-cancel")})
  void aVoidAndTheResellersCancelStandInEitherOrderAndLeaveNoCredit() throws Exception {
    var s = shop("payment-void-cancel");
    for (var buyer : List.of(s.rosa(), s.ben())) {
      long order = buyer.placed();
      long payment = PaymentApi.recorded(buyer.id(), "200", line(order, "200"));
      Supplier<Response> theVoid = () -> PaymentApi.voided(payment, "\"Typed twice\"");
      Supplier<Response> theCancel = () -> PaymentApi.cancelByLink(buyer.token(), order);
      boolean voidFirst = buyer == s.rosa();
      var answers =
          BlockedRequest.whileChained(
              source,
              writing("reseller", buyer.id()),
              voidFirst ? theVoid : theCancel,
              voidFirst ? theCancel : theVoid);
      assertEquals(List.of(200, 200), statuses(answers));
      assertEquals("cancelled", status(order));
      creditIs(buyer, 0);
    }
  }

  // A-K4: the owner's cancel takes the order alone, so it does not wait for a void.
  @Test
  @TestSecurity(
      user = "payment-void-owner-cancel",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-void-owner-cancel")})
  void theOwnersCancelPassesAVoidThatHoldsTheReseller() throws Exception {
    var s = shop("payment-void-owner-cancel");
    long order = s.rosa().placed();
    long payment = PaymentApi.recorded(s.rosa().id(), "200", line(order, "200"));
    var answer =
        BlockedRequest.whileHeld(
            source,
            writing("reseller", s.rosa().id()),
            holder -> {
              PaymentApi.cancel(order).then().statusCode(200);
              creditIs(s.rosa(), 200);
            },
            true,
            () -> PaymentApi.voided(payment, "\"Typed twice\""));
    answer.then().statusCode(200).body("allocations.counted", contains(false));
    creditIs(s.rosa(), 0);
  }

  /** What the lines of a reseller's payments come to. */
  private static float applied(PaymentShop.Buyer buyer) {
    List<Float> amounts =
        PaymentApi.page(buyer.id(), "")
            .then()
            .statusCode(200)
            .extract()
            .jsonPath()
            .getList("items.allocations.amount.flatten()", Float.class);
    return (float) amounts.stream().mapToDouble(Float::doubleValue).sum();
  }

  // C-K1, T4
  @Test
  @TestSecurity(
      user = "credit-race",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "credit-race")})
  void twoUsesOfOneCreditTakeNoMoreThanThereIs() throws Exception {
    var s = shop("credit-race");
    PaymentApi.recorded(s.rosa().id(), "1200");
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            writing("reseller", s.rosa().id()),
            true,
            List.of(
                () -> PaymentApi.credit(s.rosa().thousand()),
                () -> PaymentApi.credit(s.rosa().fiveHundred())));
    assertEquals(List.of(201, 201), statuses(answers));
    assertEquals(1200, applied(s.rosa()));
    creditIs(s.rosa(), 0);
  }

  // C-K1, T5
  @Test
  @TestSecurity(
      user = "credit-race-key",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "credit-race-key")})
  void aUseOfCreditSentTwiceAtOnceIsMadeOnce() throws Exception {
    var s = shop("credit-race-key");
    PaymentApi.recorded(s.rosa().id(), "100");
    String sent = PaymentApi.creditKey(java.util.UUID.randomUUID());
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            writing("reseller", s.rosa().id()),
            true,
            List.of(
                () -> PaymentApi.credit(s.rosa().thousand(), sent),
                () -> PaymentApi.credit(s.rosa().thousand(), sent)));
    assertEquals(List.of(200, 201), statuses(answers));
    assertEquals(100, applied(s.rosa()));
  }

  // C-K1, T6: a void of a payment and a use of what is left of it are in turn, in either order.
  @Test
  @TestSecurity(
      user = "credit-void",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "credit-void")})
  void aVoidAndAUseOfItsCreditInEitherOrderLeaveNothingPaidAndNoCredit() throws Exception {
    var s = shop("credit-void");
    for (var buyer : List.of(s.rosa(), s.ben())) {
      long payment = PaymentApi.recorded(buyer.id(), "300");
      Supplier<Response> theVoid = () -> PaymentApi.voided(payment, "\"Typed twice\"");
      Supplier<Response> theUse = () -> PaymentApi.credit(buyer.thousand());
      boolean voidFirst = buyer == s.rosa();
      var answers =
          BlockedRequest.whileChained(
              source,
              writing("reseller", buyer.id()),
              voidFirst ? theVoid : theUse,
              voidFirst ? theUse : theVoid);
      assertEquals(
          voidFirst ? List.of(200, 409) : List.of(201, 200),
          answers.stream().map(Response::statusCode).toList());
      PaymentApi.receivable(buyer.id())
          .then()
          .body("credit", is(0.0f))
          .body("owed", is(1800.0f))
          .body("orders[0].amountPaid", is(0.0f));
      PaymentApi.page(buyer.id(), "")
          .then()
          .body("items[0].allocations.counted", is(voidFirst ? List.of() : List.of(false)));
    }
  }

  // C-K1, T6: the order is held too, so none is cancelled between what it owes and its line.
  @Test
  @TestSecurity(
      user = "credit-cancel",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "credit-cancel")})
  void aUseOfCreditWaitsForACancelAndIsThenRefused() throws Exception {
    var s = shop("credit-cancel");
    long order = s.rosa().placed();
    PaymentApi.recorded(s.rosa().id(), "200");
    var answer =
        BlockedRequest.whileHeld(
            source,
            holder ->
                TestSql.execute(
                    holder,
                    "UPDATE sales_order SET status = 'cancelled', cancelled_at = now() WHERE id"
                        + " = ?",
                    order),
            true,
            () -> PaymentApi.credit(order));
    answer.then().statusCode(409).body("detail", is("Order 4 is cancelled"));
    assertEquals(0, applied(s.rosa()));
  }

  // C-K1, T6: the reseller first, then the order, as a cancel by the reseller takes them (ADR 0013).
  @Test
  @TestSecurity(
      user = "credit-order-of-locks",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "credit-order-of-locks")})
  void aUseOfCreditThatWaitsForItsResellerDoesNotHoldTheOrder() throws Exception {
    var s = shop("credit-order-of-locks");
    long order = s.rosa().thousand();
    PaymentApi.recorded(s.rosa().id(), "200");
    var answer =
        BlockedRequest.whileHeld(
            source,
            writing("reseller", s.rosa().id()),
            holder ->
                TestSql.one(
                    holder, "SELECT id FROM sales_order WHERE id = ? FOR UPDATE NOWAIT", order),
            true,
            () -> PaymentApi.credit(order));
    answer.then().statusCode(201);
    assertEquals(200, applied(s.rosa()));
  }

  // The time of a line is that of its writing, not of when its request came.
  @Test
  @TestSecurity(
      user = "credit-later",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "credit-later")})
  void aUseOfCreditThatWaitedIsOfWhenItWasMade() throws Exception {
    var s = shop("credit-later");
    PaymentApi.recorded(s.rosa().id(), "200");
    var after = manila(PaymentShop.TODAY + "T15:00:09");
    var answer =
        BlockedRequest.whileLocked(
            source,
            clock,
            "SELECT id FROM reseller WHERE id = ? FOR UPDATE",
            s.rosa().id(),
            manila(PaymentShop.TODAY + "T15:00:01"),
            after,
            () -> PaymentApi.credit(s.rosa().thousand()));
    answer.then().statusCode(201).body("payments[0].allocations.at", contains(after.toString()));
  }
}
