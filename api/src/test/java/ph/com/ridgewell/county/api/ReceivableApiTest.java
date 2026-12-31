package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.PaymentApi.line;
import static ph.com.ridgewell.county.api.PaymentApi.payment;
import static ph.com.ridgewell.county.api.PaymentApi.receivable;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** What a reseller owes and has left over (plan PI16, PR A). */
@QuarkusTest
class ReceivableApiTest {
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

  private long order(
      PaymentShop s, long number, String status, String delivery, String packs)
      throws SQLException {
    try (Connection c = source.getConnection()) {
      return PaymentShop.order(
          c, s.tenant(), s.ham(), s.rosa().id(), number, status, delivery, packs);
    }
  }

  // A-P2
  @Test
  @TestSecurity(
      user = "receivable-credit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receivable-credit")})
  void whatNoOrderTakesIsCreditAndOnlyWhatIsDeliveredIsOwed() throws SQLException {
    var s = shop("receivable-credit");
    long rosa = s.rosa().id();
    receivable(rosa)
        .then()
        .statusCode(200)
        .body("size()", is(5))
        .body("resellerId", is((int) rosa))
        .body("owed", is(1800.0f))
        .body("credit", is(0.0f));
    PaymentApi.record(
            rosa,
            payment(
                "1500",
                line(s.rosa().thousand(), "1000"),
                line(s.rosa().threeHundred(), "300")))
        .then()
        .statusCode(201)
        .body("unapplied", is(200.0f));
    receivable(rosa).then().body("owed", is(500.0f)).body("credit", is(200.0f));
    PaymentApi.record(rosa, payment("400"))
        .then()
        .statusCode(201)
        .body("allocations", empty())
        .body("unapplied", is(400.0f));
    PaymentApi.recorded(rosa, "50", line(s.rosa().placed(), "50"));
    receivable(rosa).then().body("owed", is(500.0f)).body("credit", is(600.0f));
    receivable(s.ben().id()).then().body("owed", is(1800.0f)).body("credit", is(0.0f));
  }

  // A-L2
  @Test
  @TestSecurity(
      user = "receivable-orders",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receivable-orders")})
  void theOrdersThatOweComeByDeliveryDateThenNumberWithWhatIsPaid() throws SQLException {
    var s = shop("receivable-orders");
    long later = order(s, 12, "confirmed", "2026-12-29", "2");
    long first = order(s, 11, "delivered", "2026-12-20", "1.5");
    order(s, 13, "cancelled", "2026-12-20", "4");
    PaymentApi.recorded(
        s.rosa().id(),
        "1400",
        line(s.rosa().thousand(), "1000"),
        line(s.rosa().fiveHundred(), "100.25"));
    receivable(s.rosa().id())
        .then()
        .statusCode(200)
        .body("moreOrders", is(false))
        .body(
            "orders.id",
            contains(
                (int) first,
                (int) s.rosa().fiveHundred(),
                (int) later,
                (int) s.rosa().threeHundred(),
                (int) s.rosa().placed()))
        .body("orders.number", contains(11, 2, 12, 3, 4))
        .body(
            "orders.deliveryDate",
            contains("2026-12-20", "2026-12-29", "2026-12-29", "2026-12-30", "2027-01-02"))
        .body(
            "orders.status",
            contains("delivered", "delivered", "confirmed", "delivered", "placed"))
        .body("orders.total", contains(150.0f, 500.0f, 200.0f, 300.0f, 200.0f))
        .body("orders.amountPaid", contains(0.0f, 100.25f, 0.0f, 0.0f, 0.0f))
        .body("orders.amountDue", contains(150.0f, 399.75f, 200.0f, 300.0f, 200.0f))
        .body("orders[0].size()", is(7));
  }

  // A-L2, T17
  @Test
  @TestSecurity(
      user = "receivable-many",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receivable-many")})
  void theFirst200OrdersThatOweAreSentAndThatThereAreMore() throws SQLException {
    var s = shop("receivable-many");
    // With the four of the shop they are 200, and then 201.
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c,
          "INSERT INTO sales_order(tenant_id,branch_id,reseller_id,number,placed_at,delivery_date,"
              + "status,total,idempotency_key) SELECT o.tenant_id, o.branch_id, o.reseller_id,"
              + " 100 + n, o.placed_at, o.delivery_date, 'delivered', 10, gen_random_uuid()"
              + " FROM sales_order o, generate_series(1, 196) n WHERE o.id = ?",
          s.rosa().thousand());
    }
    receivable(s.rosa().id())
        .then()
        .body("orders", hasSize(200))
        .body("moreOrders", is(false))
        .body("owed", is(3760.0f));
    order(s, 900, "delivered", "2026-12-01", "1");
    receivable(s.rosa().id())
        .then()
        .body("orders", hasSize(200))
        .body("orders[0].number", is(900))
        .body("moreOrders", is(true))
        .body("owed", is(3860.0f));
  }

  // A-P4, PD4
  @Test
  @TestSecurity(
      user = "receivable-cancelled",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receivable-cancelled")})
  void whatWasPaidForACancelledOrderIsCredit() throws SQLException {
    var s = shop("receivable-cancelled");
    long rosa = s.rosa().id();
    long byOwner = order(s, 11, "placed", "2027-01-02", "5");
    long byReseller = order(s, 12, "placed", "2027-01-02", "5");
    var first = payment("500", line(byOwner, "500"));
    var second = payment("700", line(byReseller, "500"), line(s.rosa().thousand(), "200"));
    PaymentApi.record(rosa, first).then().statusCode(201);
    PaymentApi.record(rosa, second).then().statusCode(201);
    receivable(rosa).then().body("owed", is(1600.0f)).body("credit", is(0.0f));

    PaymentApi.cancel(byOwner).then().statusCode(200).body("status", is("cancelled"));
    receivable(rosa).then().body("owed", is(1600.0f)).body("credit", is(500.0f));
    PaymentApi.cancelByLink(s.rosa().token(), byReseller)
        .then()
        .statusCode(200)
        .body("status", is("cancelled"));
    receivable(rosa)
        .then()
        .body("owed", is(1600.0f))
        .body("credit", is(1000.0f))
        .body("orders.number", contains(1, 2, 3, 4));

    // The same requests again are answered with the payments as they are now.
    PaymentApi.record(rosa, first)
        .then()
        .statusCode(200)
        .body("unapplied", is(500.0f))
        .body("allocations.counted", contains(false))
        .body("allocations.amount", contains(500.0f));
    PaymentApi.record(rosa, second)
        .then()
        .statusCode(200)
        .body("unapplied", is(500.0f))
        .body("allocations.counted", contains(false, true));
  }

  // ADR 0026, Security: credit is never below zero, whenever a payment commits beside the read.
  @Test
  @TestSecurity(
      user = "receivable-beside",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "receivable-beside")})
  void aPaymentThatCommitsWhileTheCreditIsReadIsInItWholeOrNotAtAll() throws SQLException {
    var s = shop("receivable-beside");
    long rosa = s.rosa().id();
    int statements =
        CountStatementHook.statementsOf(() -> receivable(rosa).then().statusCode(200));
    List<Float> credits = new ArrayList<>();
    for (int nth = 1; nth <= statements; nth++) {
      CountStatementHook.beforeStatement(nth, () -> paidElsewhere(s));
      try {
        credits.add(receivable(rosa).then().statusCode(200).extract().path("credit"));
      } finally {
        assertFalse(CountStatementHook.disarm(), "The read had fewer statements");
      }
    }
    assertEquals(Collections.nCopies(statements, 0.0f), credits);
  }

  /** One peso, all of it for an order, committed by another connection. */
  private void paidElsewhere(PaymentShop s) {
    CompletableFuture.runAsync(
            () -> {
              try (Connection c = source.getConnection()) {
                c.setAutoCommit(false);
                long id =
                    PaymentFixtures.payment(
                        c, s.tenant(), s.rosa().id(), "1", PaymentShop.TODAY);
                PaymentFixtures.line(
                    c, s.tenant(), s.rosa().id(), id, s.rosa().thousand(), "1");
                c.commit();
              } catch (SQLException e) {
                throw new IllegalStateException(e);
              }
            })
        .orTimeout(30, TimeUnit.SECONDS)
        .join();
  }
}
