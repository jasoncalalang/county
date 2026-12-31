package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** Payments across tenants, and for callers who are of none (plan PI16, A-I1, A-I2, A-Z2 and C-I1). */
@QuarkusTest
class PaymentIsolationTest {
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

  private List<Object> stored(PaymentShop... shops) throws SQLException {
    try (Connection c = source.getConnection()) {
      List<Object> stored = new ArrayList<>();
      for (var shop : shops) stored.addAll(PaymentApi.stored(c, shop.tenant()));
      return stored;
    }
  }

  private static void notFound(Response response) {
    response
        .then()
        .statusCode(404)
        .contentType("application/problem+json")
        .body("detail", is("Not found"))
        .body("errors.size()", is(0));
  }

  // A-I1
  @Test
  @TestSecurity(
      user = "payment-iso-record",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-iso-record")})
  void nothingIsRecordedForAResellerOrAnOrderOfAnotherBusiness() throws SQLException {
    var a = shop("payment-iso-record-" + UUID.randomUUID());
    var b = shop("payment-iso-record");
    long theirs = a.rosa().thousand();
    notFound(PaymentApi.record(a.rosa().id(), payment("100")));
    notFound(PaymentApi.record(a.rosa().id(), payment("100", line(theirs, "100"))));
    notFound(PaymentApi.record(b.rosa().id(), payment("100", line(theirs, "100"))));
    notFound(
        PaymentApi.record(
            b.rosa().id(),
            payment("200", line(b.rosa().thousand(), "100"), line(theirs, "100"))));
    notFound(PaymentApi.record(b.rosa().id(), payment("100", line(Long.MAX_VALUE, "100"))));
    notFound(PaymentApi.record(Long.MAX_VALUE, payment("100")));
    assertEquals(List.of(), stored(a, b));
    PaymentApi.recorded(b.rosa().id(), "100", line(b.rosa().thousand(), "100"));
  }

  // A-I1, T5: a key is a business's own, so one spent elsewhere is neither refused nor told of.
  @Test
  @TestSecurity(
      user = "payment-iso-key",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-iso-key")})
  void aKeyThatAnotherBusinessUsedRecordsAPaymentHere() throws SQLException {
    var a = shop("payment-iso-key-" + UUID.randomUUID());
    var b = shop("payment-iso-key");
    var key = UUID.randomUUID();
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c, PaymentFixtures.PAYMENT, a.rosa().id(), "100", "cash", PaymentShop.TODAY, key,
          a.tenant());
    }
    var before = stored(a);
    PaymentApi.record(
            b.rosa().id(),
            PaymentApi.with(payment("100"), "idempotencyKey", "\"" + key + "\""))
        .then()
        .statusCode(201);
    assertEquals(before, stored(a));
    assertEquals(1, stored(b).size());
  }

  // C-I1, T5: nor is one that put credit on an order there.
  @Test
  @TestSecurity(
      user = "payment-iso-credit-key",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-iso-credit-key")})
  void aKeyThatAnotherBusinessUsedCreditUnderPutsCreditOnAnOrderHere() throws SQLException {
    var a = shop("payment-iso-credit-key-" + UUID.randomUUID());
    var b = shop("payment-iso-credit-key");
    var key = UUID.randomUUID();
    try (Connection c = source.getConnection()) {
      long payment =
          PaymentFixtures.payment(c, a.tenant(), a.rosa().id(), "100", PaymentShop.TODAY);
      PaymentFixtures.credited(c, a, payment, a.rosa().thousand(), "100", key);
    }
    var before = stored(a);
    PaymentApi.recorded(b.rosa().id(), "100");
    PaymentApi.credit(b.rosa().thousand(), PaymentApi.creditKey(key))
        .then()
        .statusCode(201)
        .body("amountPaid", is(100.0f));
    assertEquals(before, stored(a));
  }

  // A-Z2
  @Test
  void aLinkIsNoCredentialOnAnyOperationOfPayments() throws SQLException {
    var s = shop("payment-iso-link-" + UUID.randomUUID());
    for (String operation : PaymentApi.operations())
      given()
          .basePath("")
          .header("Authorization", "Bearer " + s.rosa().token())
          .contentType("application/json")
          .body(AccessTable.validBody(operation))
          .request(
              operation.split(" ")[0],
              "/api/" + operation.split(" ")[1].replace("{id}", String.valueOf(s.rosa().id())))
          .then()
          .statusCode(401);
    assertEquals(List.of(), stored(s));
  }

  // A-I1
  @Test
  @TestSecurity(
      user = "payment-iso-owed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-iso-owed")})
  void whatAResellerOfAnotherBusinessOwesIsNotTold() throws SQLException {
    var a = shop("payment-iso-owed-" + UUID.randomUUID());
    var b = shop("payment-iso-owed");
    notFound(PaymentApi.receivable(a.rosa().id()));
    notFound(PaymentApi.receivable(Long.MAX_VALUE));
    PaymentApi.receivable(b.rosa().id()).then().statusCode(200);
  }

  // A-I1
  @Test
  @TestSecurity(
      user = "payment-iso-void",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-iso-void")})
  void aPaymentOfAnotherBusinessIsNotVoided() throws SQLException {
    var a = shop("payment-iso-void-" + UUID.randomUUID());
    var b = shop("payment-iso-void");
    long theirs;
    try (Connection c = source.getConnection()) {
      theirs = PaymentFixtures.payment(c, a.tenant(), a.rosa().id(), "100", PaymentShop.TODAY);
    }
    var before = stored(a);
    notFound(PaymentApi.voided(theirs, "\"Not mine\""));
    assertEquals(before, stored(a, b));
    long mine = PaymentApi.recorded(b.rosa().id(), "100");
    PaymentApi.voided(mine, "\"Mine\"").then().statusCode(200);
    assertEquals(before, stored(a));
  }

  // A-I1
  @Test
  @TestSecurity(
      user = "payment-iso-list",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-iso-list")})
  void thePaymentsOfAnotherBusinessAreNotListed() throws SQLException {
    var a = shop("payment-iso-list-" + UUID.randomUUID());
    var b = shop("payment-iso-list");
    try (Connection c = source.getConnection()) {
      PaymentFixtures.payment(c, a.tenant(), a.rosa().id(), "100", PaymentShop.TODAY);
    }
    notFound(PaymentApi.page(a.rosa().id(), ""));
    notFound(PaymentApi.page(Long.MAX_VALUE, ""));
    PaymentApi.page(b.rosa().id(), "")
        .then()
        .statusCode(200)
        .body("items", org.hamcrest.Matchers.empty());
  }

  // C-I1, T1: both have credit and an order that owes, so only the business is in the way.
  @Test
  @TestSecurity(
      user = "payment-iso-credit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-iso-credit")})
  void noCreditIsPutOnAnOrderOfAnotherBusiness() throws SQLException {
    var a = shop("payment-iso-credit-" + UUID.randomUUID());
    var b = shop("payment-iso-credit");
    try (Connection c = source.getConnection()) {
      PaymentFixtures.payment(c, a.tenant(), a.rosa().id(), "100", PaymentShop.TODAY);
    }
    PaymentApi.recorded(b.rosa().id(), "100");
    var before = stored(a, b);
    notFound(PaymentApi.credit(a.rosa().thousand()));
    notFound(PaymentApi.credit(Long.MAX_VALUE));
    assertEquals(before, stored(a, b));
    PaymentApi.credit(b.rosa().thousand())
        .then()
        .statusCode(201)
        .body("amountPaid", is(100.0f));
  }

  // A-I2, T2: the two businesses have resellers of one name and orders of the same numbers.
  @Test
  @TestSecurity(
      user = "payment-iso-figures",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-iso-figures")})
  void whatAnotherBusinessIsPaidVoidsAndCancelsLeavesEveryFigureAsItWas() throws SQLException {
    var a = shop("payment-iso-figures-" + UUID.randomUUID());
    var b = shop("payment-iso-figures");
    PaymentApi.recorded(b.rosa().id(), "450", line(b.rosa().fiveHundred(), "400"));
    var before = figures(b);
    try (Connection c = source.getConnection()) {
      PaymentFixtures.paidInEveryWay(c, a);
    }
    assertEquals(before, figures(b));
    PaymentApi.receivable(b.rosa().id())
        .then()
        .body("owed", is(1400.0f))
        .body("credit", is(50.0f));
  }

  /** Every answer that says what is paid or owed, as sent. */
  private static List<String> figures(PaymentShop s) {
    String rosa = "resellers/" + s.rosa().id();
    String december = "?from=2026-12-01&to=2027-01-31";
    return List.of(
            "orders",
            "orders/" + s.rosa().fiveHundred(),
            "resellers",
            rosa + "/receivable",
            rosa + "/payments",
            rosa + "/statement" + december,
            "exports/orders" + december,
            "exports/sales-by-reseller" + december,
            "exports/sales-by-product" + december,
            "exports/sales-by-date" + december)
        .stream()
        .map(
            path ->
                given()
                    .basePath("")
                    .accept("*/*")
                    .get("/api/" + path)
                    .then()
                    .statusCode(200)
                    .extract()
                    .asString())
        .toList();
  }
}
