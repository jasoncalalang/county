package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.PaymentApi.line;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** What an order says is paid of it, in the list and opened (plan PI16, A-O1). */
@QuarkusTest
class PaymentOrderApiTest {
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

  private static Response open(long order) {
    return given().basePath("").get("/api/orders/" + order);
  }

  @Test
  @TestSecurity(
      user = "order-money",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "order-money")})
  void anOrderSaysWhatIsPaidOfItAndWhatIsLeftInTheListAndOpened() throws SQLException {
    var s = shop("order-money");
    var rosa = s.rosa();
    PaymentApi.recorded(
        rosa.id(),
        "1450.50",
        line(rosa.thousand(), "1000"),
        line(rosa.fiveHundred(), "250.50"),
        line(rosa.placed(), "200"));
    PaymentApi.cancel(rosa.placed()).then().statusCode(200);

    // By number within a status, the highest first: 300.00, 500.00 and 1,000.00, then cancelled.
    given()
        .basePath("")
        .queryParam("q", "Rosa")
        .get("/api/orders")
        .then()
        .statusCode(200)
        .body("items.number", contains(3, 2, 1, 4))
        .body("items.amountPaid", contains(0.0f, 250.5f, 1000.0f, 0.0f))
        .body("items.amountDue", contains(300.0f, 249.5f, 0.0f, 0.0f))
        .body("items.paymentStatus", contains("unpaid", "part_paid", "paid", "unpaid"))
        .body("items.paid", contains(false, false, true, false));

    long[] orders = {rosa.threeHundred(), rosa.fiveHundred(), rosa.thousand(), rosa.placed()};
    float[] paid = {0, 250.5f, 1000, 0};
    float[] due = {300, 249.5f, 0, 0};
    String[] states = {"unpaid", "part_paid", "paid", "unpaid"};
    for (int i = 0; i < orders.length; i++)
      open(orders[i])
          .then()
          .statusCode(200)
          .body("amountPaid", is(paid[i]))
          .body("amountDue", is(due[i]))
          .body("paymentStatus", is(states[i]))
          .body("paid", is(states[i].equals("paid")))
          .body("paidAt", nullValue());
  }

  @Test
  @TestSecurity(
      user = "order-payments",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "order-payments")})
  void anOpenedOrderListsWhatWasPaidForItNewestFirstAVoidedPaymentToo() throws SQLException {
    var s = shop("order-payments");
    var rosa = s.rosa();
    long wrong = PaymentApi.recorded(rosa.id(), "300", line(rosa.fiveHundred(), "300"));
    PaymentApi.voided(wrong, "\"Typed twice\"").then().statusCode(200);
    long right =
        PaymentApi.recorded(
            rosa.id(), "400", line(rosa.thousand(), "50"), line(rosa.fiveHundred(), "200"));
    PaymentApi.recorded(rosa.id(), "10", line(rosa.thousand(), "10"));

    open(rosa.fiveHundred())
        .then()
        .statusCode(200)
        .body("amountPaid", is(200.0f))
        .body("payments.id", contains((int) right, (int) wrong))
        .body("payments[0].amount", is(400.0f))
        .body("payments[0].unapplied", is(150.0f))
        .body("payments[0].reference", is("GC-7781"))
        .body("payments[0].allocations.orderNumber", contains(1, 2))
        .body("payments[0].voided", nullValue())
        .body("payments[1].voided.reason", is("Typed twice"))
        .body("payments[1].allocations.counted", contains(false));
    open(rosa.thousand()).then().body("payments", hasSize(2));
    open(rosa.threeHundred()).then().body("payments", empty());
    open(s.ben().fiveHundred()).then().body("payments", empty());

    // What an action on the order answers says the same.
    PaymentApi.recorded(rosa.id(), "80", line(rosa.placed(), "80"));
    PaymentApi.confirm(rosa.placed())
        .then()
        .statusCode(200)
        .body("amountPaid", is(80.0f))
        .body("amountDue", is(120.0f))
        .body("paymentStatus", is("part_paid"))
        .body("payments.amount", contains(80.0f));
  }

  /** So many payments of 1.00 for an order; their ids, the newest first. */
  private List<Integer> paidInOnes(PaymentShop s, long order, int count) throws SQLException {
    var ids = new ArrayList<Integer>();
    long rosa = s.rosa().id();
    try (Connection c = source.getConnection()) {
      for (int i = 0; i < count; i++) {
        long payment = PaymentFixtures.payment(c, s.tenant(), rosa, "1", PaymentShop.TODAY);
        PaymentFixtures.line(c, s.tenant(), rosa, payment, order, "1");
        ids.add((int) payment);
      }
    }
    return ids.reversed();
  }

  // T17: all of them are in the reseller's own list.
  @Test
  @TestSecurity(
      user = "order-many-payments",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "order-many-payments")})
  void anOpenedOrderListsItsNewest50PaymentsAndSaysThatThereAreMore() throws SQLException {
    var s = shop("order-many-payments");
    long placed = s.rosa().placed();
    var newest = paidInOnes(s, placed, 51).subList(0, 50);
    open(placed)
        .then()
        .statusCode(200)
        .body("payments.id", is(newest))
        .body("morePayments", is(true))
        .body("amountPaid", is(51.0f))
        .body("amountDue", is(149.0f));
    PaymentApi.confirm(placed)
        .then()
        .statusCode(200)
        .body("payments.id", is(newest))
        .body("morePayments", is(true))
        .body("amountPaid", is(51.0f));

    var all = paidInOnes(s, s.rosa().thousand(), 50);
    open(s.rosa().thousand())
        .then()
        .body("payments.id", is(all))
        .body("morePayments", is(false));
    open(s.rosa().threeHundred())
        .then()
        .body("payments", empty())
        .body("morePayments", is(false));
  }

  // A-X1, T12: the link says that an order is paid, as it did, and nothing of how.
  @Test
  @TestSecurity(
      user = "order-link",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "order-link")})
  void aLinkIsToldThatNothingIsOwedAndNothingElse() throws SQLException {
    var s = shop("order-link");
    var rosa = s.rosa();
    PaymentApi.recorded(rosa.id(), "499", line(rosa.fiveHundred(), "499"));
    var before = byLink(rosa.token(), rosa.fiveHundred());
    assertEquals(false, before.get("paid"));
    PaymentApi.recorded(rosa.id(), "1", line(rosa.fiveHundred(), "1"));
    var after = byLink(rosa.token(), rosa.fiveHundred());
    assertEquals(true, after.get("paid"));
    assertNull(after.get("paidAt"));
    assertEquals(
        Set.of(
            "id",
            "resellerId",
            "resellerName",
            "number",
            "placedAt",
            "deliveryDate",
            "status",
            "total",
            "note",
            "paid",
            "confirmedAt",
            "deliveredAt",
            "cancelledAt",
            "paidAt",
            "lines",
            "events"),
        after.keySet());
  }

  private static Map<String, Object> byLink(String token, long order) {
    return given()
        .basePath("")
        .get("/api/order/" + token + "/orders/" + order)
        .then()
        .statusCode(200)
        .extract()
        .jsonPath()
        .getMap("$");
  }
}
