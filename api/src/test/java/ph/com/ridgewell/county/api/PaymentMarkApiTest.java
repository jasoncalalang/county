package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.PaymentApi.line;
import static ph.com.ridgewell.county.api.PaymentApi.payment;
import static ph.com.ridgewell.county.api.PaymentApi.receivable;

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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** An order marked paid as before payments were recorded: the mark stands (plan PI16, A-G1). */
@QuarkusTest
class PaymentMarkApiTest {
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

  private static Response mark(long order) {
    return given().basePath("").post("/api/orders/" + order + "/mark-paid");
  }

  private static Response deliveredAsPaid(long order) {
    PaymentApi.confirm(order).then().statusCode(200);
    return given()
        .basePath("")
        .contentType("application/json")
        .body("{\"paid\":true}")
        .post("/api/orders/" + order + "/deliver");
  }

  private static void isPaidInFull(Response order, float total) {
    order
        .then()
        .statusCode(200)
        .body("paid", is(true))
        .body("paidAt", is("2026-12-31T07:00:00Z"))
        .body("amountPaid", is(total))
        .body("amountDue", is(0.0f))
        .body("paymentStatus", is("paid"));
  }

  // T7
  @Test
  @TestSecurity(
      user = "mark-alone",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "mark-alone")})
  void anOrderMarkedPaidOwesNothingAndTakesNoPayment() throws SQLException {
    var s = shop("mark-alone");
    var rosa = s.rosa();
    isPaidInFull(mark(rosa.fiveHundred()), 500);
    isPaidInFull(deliveredAsPaid(rosa.placed()), 200);
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), PaymentApi.stored(c, s.tenant()));
    }
    given()
        .basePath("")
        .queryParam("q", "Rosa")
        .get("/api/orders")
        .then()
        .body("items.number", contains(4, 3, 2, 1))
        .body("items.amountPaid", contains(200.0f, 0.0f, 500.0f, 0.0f))
        .body("items.paymentStatus", contains("paid", "unpaid", "paid", "unpaid"));
    receivable(rosa.id())
        .then()
        .body("owed", is(1300.0f))
        .body("credit", is(0.0f))
        .body("orders.number", contains(1, 3));

    PaymentApi.record(rosa.id(), payment("100", line(rosa.fiveHundred(), "100")))
        .then()
        .statusCode(409)
        .contentType("application/problem+json")
        .body("detail", is("Order 2 is marked paid"));
    PaymentApi.record(
            rosa.id(),
            payment("400", line(rosa.thousand(), "200"), line(rosa.placed(), "200")))
        .then()
        .statusCode(409)
        .body("detail", is("Order 4 is marked paid"));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), PaymentApi.stored(c, s.tenant()));
    }
  }

  // T20
  @Test
  @TestSecurity(
      user = "mark-after-a-part",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "mark-after-a-part")})
  void anOrderPaidInPartAndThenMarkedIsPaidAndItsPaymentStaysApplied() throws SQLException {
    var s = shop("mark-after-a-part");
    var rosa = s.rosa();
    var sent = payment("450", line(rosa.thousand(), "400"));
    PaymentApi.record(rosa.id(), sent).then().statusCode(201);
    receivable(rosa.id()).then().body("owed", is(1400.0f)).body("credit", is(50.0f));

    var marked = mark(rosa.thousand());
    isPaidInFull(marked, 1000);
    marked
        .then()
        .body("payments.amount", contains(450.0f))
        .body("payments[0].unapplied", is(50.0f))
        .body("payments[0].allocations.counted", contains(true));
    receivable(rosa.id())
        .then()
        .body("owed", is(800.0f))
        .body("credit", is(50.0f))
        .body("orders.number", contains(2, 3, 4));
    // The payment sent again is the one that was recorded, not one more for a marked order.
    PaymentApi.record(rosa.id(), sent).then().statusCode(200);
    // And one for no order is taken.
    PaymentApi.record(rosa.id(), payment("20"))
        .then()
        .statusCode(201)
        .body("allocations", empty());
  }
}
