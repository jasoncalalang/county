package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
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

/** The void of a payment recorded by mistake (plan PI16, A-D1). */
@QuarkusTest
class PaymentVoidApiTest {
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
      var s = PaymentShop.make(c, owner);
      TestSql.execute(
          c, "UPDATE app_user SET display_name = 'Aling Cora' WHERE id = ?", s.owner(c));
      return s;
    }
  }

  private List<Object> stored(PaymentShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PaymentApi.stored(c, s.tenant());
    }
  }

  @Test
  @TestSecurity(
      user = "void-counts",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "void-counts")})
  void aVoidedPaymentStaysAndCountsForNothing() throws SQLException {
    var s = shop("void-counts");
    long rosa = s.rosa().id();
    PaymentApi.recorded(rosa, "100", line(s.rosa().fiveHundred(), "100"));
    long wrong =
        PaymentApi.recorded(
            rosa,
            "1250",
            line(s.rosa().thousand(), "1000"),
            line(s.rosa().fiveHundred(), "200"));
    receivable(rosa).then().body("owed", is(500.0f)).body("credit", is(50.0f));

    clock.pin(manila(PaymentShop.TODAY + "T16:30:00"));
    PaymentApi.voided(wrong, "\"  Typed twice \"")
        .then()
        .statusCode(200)
        .body("id", is((int) wrong))
        .body("amount", is(1250.0f))
        .body("recordedAt", is("2026-12-31T07:00:00Z"))
        .body("unapplied", is(0.0f))
        .body("allocations.counted", contains(false, false))
        .body("voided.size()", is(3))
        .body("voided.reason", is("Typed twice"))
        .body("voided.at", is("2026-12-31T08:30:00Z"))
        .body("voided.byName", is("Aling Cora"));
    receivable(rosa)
        .then()
        .body("owed", is(1700.0f))
        .body("credit", is(0.0f))
        .body("orders.amountPaid", contains(0.0f, 100.0f, 0.0f, 0.0f));
    // What it was for can be paid again.
    PaymentApi.recorded(rosa, "1000", line(s.rosa().thousand(), "1000"));
  }

  @Test
  @TestSecurity(
      user = "void-again",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "void-again")})
  void aPaymentVoidedAgainKeepsItsFirstReason() throws SQLException {
    var s = shop("void-again");
    var sent = payment("300", line(s.rosa().threeHundred(), "300"));
    long payment =
        PaymentApi.record(s.rosa().id(), sent).then().statusCode(201).extract().jsonPath().getLong("id");
    var first = PaymentApi.voided(payment, "\"Typed twice\"");
    first.then().statusCode(200).body("voided.reason", is("Typed twice"));
    var before = stored(s);

    clock.pin(manila("2027-01-01T09:00:00"));
    var again = PaymentApi.voided(payment, "\"Another reason\"");
    again.then().statusCode(200);
    assertEquals(first.jsonPath().getMap("$"), again.jsonPath().getMap("$"));
    assertEquals(before, stored(s));
    // Its key is spent: sending it again does not record it anew.
    PaymentApi.record(s.rosa().id(), sent)
        .then()
        .statusCode(200)
        .body("voided.reason", is("Typed twice"));
  }

  @Test
  @TestSecurity(
      user = "void-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "void-refused")})
  void aVoidWithoutAGoodReasonOrOfNoPaymentIsRefused() throws SQLException {
    var s = shop("void-refused");
    long payment = PaymentApi.recorded(s.rosa().id(), "300");
    var before = stored(s);
    Map<String, String> bad = new LinkedHashMap<>();
    bad.put("null", "Enter a reason");
    bad.put("\"\"", "Enter a reason");
    bad.put("\"   \"", "Enter a reason");
    bad.put("\"" + "v".repeat(201) + "\"", "Use at most 200 characters");
    for (var each : bad.entrySet())
      PaymentApi.voided(payment, each.getKey())
          .then()
          .statusCode(422)
          .body("errors", is(Map.of("reason", each.getValue())));
    io.restassured.RestAssured.given()
        .basePath("")
        .contentType("application/json")
        .body("{}")
        .post("/api/payments/" + payment + "/void")
        .then()
        .statusCode(422)
        .body("errors", is(Map.of("reason", "Enter a reason")));
    PaymentApi.voided(Long.MAX_VALUE, "\"Typed twice\"")
        .then()
        .statusCode(404)
        .body("detail", is("Not found"));
    assertEquals(before, stored(s));
    PaymentApi.voided(payment, "\"" + "v".repeat(200) + "\"").then().statusCode(200);
  }
}
