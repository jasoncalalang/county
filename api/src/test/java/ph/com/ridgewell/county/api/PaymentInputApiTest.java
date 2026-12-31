package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.PaymentApi.line;
import static ph.com.ridgewell.county.api.PaymentApi.payment;
import static ph.com.ridgewell.county.api.PaymentApi.with;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** What a payment may not say (plan PI16, A-V1): refused on its field, and nothing is written. */
@QuarkusTest
class PaymentInputApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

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

  /** A body that is refused: the field to change, what to send there, and what says so. */
  private record Bad(String field, String json, String key, String message) {}

  private static Bad bad(String field, String json, String message) {
    return new Bad(field, json, field, message);
  }

  /** What is wrong with each of these, as {@code "field json -> what came"}; nothing when refused. */
  private static List<String> notRefused(
      long reseller, Map<String, String> good, List<Bad> bodies) {
    List<String> wrong = new ArrayList<>();
    for (Bad each : bodies) {
      var answer = PaymentApi.record(reseller, with(good, each.field(), each.json()));
      var errors =
          answer.statusCode() == 422 ? answer.jsonPath().getMap("errors", String.class, String.class) : null;
      if (!Map.of(each.key(), each.message()).equals(errors))
        wrong.add(
            each.field() + " " + each.json() + " -> " + answer.statusCode() + " " + errors);
      // Long enough to be found nowhere by chance.
      if (errors != null && each.json() != null && each.json().length() > 6)
        assertFalse(
            answer.asString().contains(each.json().replace("\"", "")), "it repeats what was sent");
    }
    return wrong;
  }

  @Test
  @TestSecurity(
      user = "payment-input",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-input")})
  void aBadValueIsRefusedOnItsFieldAndNothingIsWritten() throws SQLException {
    clock.pin(manila(PaymentShop.TODAY + "T15:00:00"));
    var s = shop("payment-input");
    var good = payment("1000", line(s.rosa().thousand(), "100"));
    String method = "Use cash, gcash, maya, bank_transfer, cheque or other";
    String tooHigh = "Use at most 9999999999.99";
    assertEquals(
        List.of(),
        notRefused(
            s.rosa().id(),
            good,
            List.of(
                bad("amount", null, "Enter an amount"),
                bad("amount", "null", "Enter an amount"),
                bad("amount", "0", "Use an amount above 0"),
                bad("amount", "-987654", "Use an amount above 0"),
                bad("amount", "987.654", "Use up to 2 decimal places"),
                bad("amount", "0.001", "Use up to 2 decimal places"),
                bad("amount", "10000000000", tooHigh),
                bad("amount", "1e400", tooHigh),
                bad("amount", "\"a lot of it\"", "Enter a number"),
                bad("method", null, method),
                bad("method", "null", method),
                bad("method", "\"\"", method),
                bad("method", "\"credit card\"", method),
                bad("method", "\"GCASH\"", method),
                bad("reference", "\"" + "r".repeat(61) + "\"", "Use at most 60 characters"),
                bad("note", "\"" + "n".repeat(201) + "\"", "Use at most 200 characters"),
                bad("paidOn", null, "Enter a day"),
                bad("paidOn", "null", "Enter a day"),
                bad("paidOn", "\"yesterday\"", "Invalid value"),
                bad("paidOn", "\"2026-12-32\"", "Invalid value"),
                bad("paidOn", "\"2027-01-01\"", "Use today or an earlier day"),
                bad("paidOn", "\"2025-12-30\"", "Use a day of the last 365"),
                bad("idempotencyKey", null, "must not be null"),
                bad("idempotencyKey", "null", "must not be null"),
                bad("idempotencyKey", "\"not-a-key-at-all\"", "Enter a UUID"),
                bad("allocations", null, "must not be null"),
                bad("allocations", "null", "must not be null"))));
    assertEquals(List.of(), stored(s));
    PaymentApi.record(s.rosa().id(), good).then().statusCode(201);
  }

  private static Bad badLine(String json, String field, String message) {
    return new Bad("allocations", json, field, message);
  }

  @Test
  @TestSecurity(
      user = "payment-input-lines",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-input-lines")})
  void aBadLineIsRefusedOnItsFieldAndNothingIsWritten() throws SQLException {
    clock.pin(manila(PaymentShop.TODAY + "T15:00:00"));
    var s = shop("payment-input-lines");
    long order = s.rosa().thousand();
    long other = s.rosa().fiveHundred();
    var good = payment("1000", line(order, "600"), line(other, "400"));
    String id = "allocations[0].orderId";
    String amount = "allocations[0].amount";
    assertEquals(
        List.of(),
        notRefused(
            s.rosa().id(),
            good,
            List.of(
                badLine("[null]", "allocations[0]", "must not be null"),
                badLine("[{\"amount\":100}]", id, "must not be null"),
                badLine("[{\"orderId\":0,\"amount\":100}]", id, "must be greater than 0"),
                badLine("[{\"orderId\":-1,\"amount\":100}]", id, "must be greater than 0"),
                badLine("[{\"orderId\":\"first\",\"amount\":100}]", id, "Enter a whole number"),
                badLine("[{\"orderId\":" + order + ".5,\"amount\":100}]", id, "Enter a whole number"),
                badLine("[{\"orderId\":" + order + "}]", amount, "Enter an amount"),
                badLine("[" + line(order, "0") + "]", amount, "Use an amount above 0"),
                badLine("[" + line(order, "-1") + "]", amount, "Use an amount above 0"),
                badLine("[" + line(order, "1.234") + "]", amount, "Use up to 2 decimal places"),
                badLine("[" + line(order, "1e400") + "]", amount, "Use at most 9999999999.99"),
                badLine(
                    "[" + line(order, "1") + "," + line(order, "2") + "]",
                    "allocations[1].orderId",
                    "This order is already on another line"),
                badLine(
                    "[" + line(order, "600") + "," + line(other, "400.01") + "]",
                    "allocations",
                    "The lines come to more than the payment"),
                badLine(
                    "["
                        + String.join(
                            ",",
                            LongStream.rangeClosed(1, 51)
                                .mapToObj(each -> line(each, "1"))
                                .toList())
                        + "]",
                    "allocations",
                    "Use at most 50 orders"))));
    assertEquals(List.of(), stored(s));
    PaymentApi.record(s.rosa().id(), good).then().statusCode(201);
  }

  // T13: 16:30 UTC is 00:30 of the next day in Manila.
  @Test
  @TestSecurity(
      user = "payment-input-day",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "payment-input-day")})
  void theDaysAPaymentMayBeOfAreCountedInManila() throws SQLException {
    clock.pin(Instant.parse("2026-12-30T16:30:00Z"));
    var s = shop("payment-input-day");
    for (String day : List.of("2026-12-31", "2025-12-31"))
      PaymentApi.record(s.rosa().id(), with(payment("1"), "paidOn", "\"" + day + "\""))
          .then()
          .statusCode(201)
          .body("paidOn", is(day));
    var before = stored(s);
    for (String day : List.of("2027-01-01", "2025-12-30"))
      PaymentApi.record(s.rosa().id(), with(payment("1"), "paidOn", "\"" + day + "\""))
          .then()
          .statusCode(422)
          .body("errors.size()", is(1))
          .body("errors.paidOn", org.hamcrest.Matchers.startsWith("Use "));
    assertEquals(before, stored(s));
  }
}
