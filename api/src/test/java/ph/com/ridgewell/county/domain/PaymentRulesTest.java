package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.PaymentRecords.Line;
import ph.com.ridgewell.county.domain.PaymentRules.Method;
import ph.com.ridgewell.county.domain.PaymentRules.State;

/** What a payment may say, and what it leaves of an order (plan PI16, A-R1). */
class PaymentRulesTest {
  private static final LocalDate TODAY = LocalDate.parse("2026-12-31");

  private static BigDecimal d(String value) {
    return value == null ? null : new BigDecimal(value);
  }

  /** What a rule answers, or the text of its refusal. */
  private static String said(Supplier<Object> rule) {
    try {
      return String.valueOf(rule.get());
    } catch (IllegalArgumentException refusal) {
      return refusal.getMessage();
    } catch (UnsupportedOperationException stub) {
      return fail("the rule is not written");
    }
  }

  private static String amount(String typed) {
    return said(() -> PaymentRules.amount(d(typed)).toPlainString());
  }

  @Test
  void theMethodsAndTheStatesAreWrittenAsTheColumnsAndTheApiSpellThem() {
    assertEquals(
        List.of("cash", "gcash", "maya", "bank_transfer", "cheque", "other"),
        Arrays.stream(Method.values()).map(Wire::wire).toList());
    assertEquals(
        List.of("unpaid", "part_paid", "paid"),
        Arrays.stream(State.values()).map(Wire::wire).toList());
  }

  @Test
  void anAmountIsAboveNothingInCentavosAndUnderTheMoneyCeiling() {
    assertEquals("Enter an amount", amount(null));
    for (String none : List.of("0", "0.00", "0e-100000", "-0.01", "-1e400"))
      assertEquals("Use an amount above 0", amount(none));
    for (String fine : List.of("0.001", "1.005", "1e-400"))
      assertEquals("Use up to 2 decimal places", amount(fine));
    for (String much : List.of("10000000000", "9999999999.991", "1e400"))
      assertEquals("Use at most 9999999999.99", amount(much));
    assertEquals("0.01", amount("0.01"));
    assertEquals("400.00", amount("400"));
    assertEquals("400.00", amount("400.0000"));
    assertEquals("9999999999.99", amount("9999999999.99"));
  }

  @Test
  void aReferenceANoteAndAReasonAreTrimmedAndThenBounded() {
    assertEquals("", said(() -> PaymentRules.reference(null)));
    assertEquals("", said(() -> PaymentRules.reference("  ")));
    assertEquals("0012 345", said(() -> PaymentRules.reference(" 0012 345 ")));
    String sixty = "r".repeat(60);
    assertEquals(sixty, said(() -> PaymentRules.reference(" " + sixty + " ")));
    assertEquals(
        "Use at most 60 characters", said(() -> PaymentRules.reference(sixty + "r")));

    String long200 = "n".repeat(200);
    assertEquals("", said(() -> PaymentRules.note(null)));
    assertEquals(long200, said(() -> PaymentRules.note(" " + long200 + " ")));
    assertEquals("Use at most 200 characters", said(() -> PaymentRules.note(long200 + "n")));

    assertEquals("Typed twice", said(() -> PaymentRules.reason(" Typed twice ")));
    assertEquals(long200, said(() -> PaymentRules.reason(" " + long200 + " ")));
    assertEquals("Use at most 200 characters", said(() -> PaymentRules.reason(long200 + "n")));
    for (String blank : new String[] {null, "", "  ", "\t\n"})
      assertEquals("Enter a reason", said(() -> PaymentRules.reason(blank)));
  }

  private static String paidOn(LocalDate day) {
    return said(() -> PaymentRules.paidOn(day, TODAY));
  }

  @Test
  void aPaymentIsDatedFromAYearBackToToday() {
    assertEquals("2026-12-31", paidOn(TODAY));
    assertEquals("2025-12-31", paidOn(TODAY.minusDays(365)));
    assertEquals("Use today or an earlier day", paidOn(TODAY.plusDays(1)));
    assertEquals("Use a day of the last 365", paidOn(TODAY.minusDays(366)));
    assertEquals("Use a day of the last 365", paidOn(LocalDate.MIN));
    assertEquals("Use today or an earlier day", paidOn(LocalDate.MAX));
  }

  private static Line line(long order, String amount) {
    return new Line(order, d(amount));
  }

  private static List<Line> lines(int count, String amount) {
    return LongStream.rangeClosed(1, count).mapToObj(order -> line(order, amount)).toList();
  }

  /** What the split is refused for, or its lines as {@code "order amount"}. */
  private static Object split(String amount, List<Line> lines) {
    try {
      return PaymentRules.split(d(amount), lines).stream()
          .map(line -> line.orderId() + " " + line.amount().toPlainString())
          .toList();
    } catch (Refusal refusal) {
      return refusal.errors();
    } catch (UnsupportedOperationException stub) {
      return fail("the split is not checked");
    }
  }

  @Test
  void aPaymentIsSplitOverNoneToFiftyOrdersOnceEach() {
    assertEquals(List.of(), split("100.00", List.of()));
    assertEquals(50, ((List<?>) split("100.00", lines(50, "1"))).size());
    assertEquals(
        Map.of("allocations", "Use at most 50 orders"), split("100.00", lines(51, "1")));
    assertEquals(
        Map.of("allocations[2].orderId", "This order is already on another line"),
        split("100.00", List.of(line(7, "1"), line(8, "1"), line(7, "1"))));
  }

  @Test
  void aLineOfASplitIsAnAmountAndTheyComeToNoMoreThanThePayment() {
    assertEquals(
        Map.of("allocations[1].amount", "Use an amount above 0"),
        split("100.00", List.of(line(7, "1"), line(8, "0"))));
    assertEquals(
        Map.of("allocations[0].amount", "Enter an amount"),
        split("100.00", List.of(line(7, null))));
    assertEquals(
        Map.of("allocations[0].amount", "Use at most 9999999999.99"),
        split("100.00", List.of(line(7, "1e400"))));
    assertEquals(
        List.of("7 60.00", "8 40.00"), split("100.00", List.of(line(7, "60"), line(8, "40"))));
    assertEquals(
        Map.of("allocations", "The lines come to more than the payment"),
        split("100.00", List.of(line(7, "60"), line(8, "40.01"))));
  }

  /** What an order of 1,000.00 with so much paid reads as: {@code "state owes"}. */
  private static String reads(String paid, boolean cancelled) {
    return said(
        () ->
            PaymentRules.state(d("1000.00"), d(paid), cancelled).wire()
                + " "
                + PaymentRules.owes(d("1000.00"), d(paid), cancelled).toPlainString());
  }

  @Test
  void anOrderIsUnpaidPartPaidOrPaidAndACancelledOneOwesNothing() {
    assertEquals("unpaid 1000.00", reads("0.00", false));
    assertEquals("part_paid 999.99", reads("0.01", false));
    assertEquals("part_paid 0.01", reads("999.99", false));
    assertEquals("paid 0.00", reads("1000.00", false));
    assertEquals("unpaid 0.00", reads("0.00", true));
  }
}
