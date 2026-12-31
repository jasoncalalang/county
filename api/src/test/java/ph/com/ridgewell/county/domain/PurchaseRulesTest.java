package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import ph.com.ridgewell.county.domain.PurchaseRules.Arrived;
import ph.com.ridgewell.county.domain.PurchaseRules.Progress;
import ph.com.ridgewell.county.domain.PurchaseRules.Status;

/** What the business buys (plan PI14, R1 to R4). */
class PurchaseRulesTest {
  private static final boolean WHOLE = false;
  private static final boolean FRACTIONAL = true;
  private static final boolean BASE = true;
  private static final boolean BIGGER = false;
  private static final LocalDate TODAY = LocalDate.of(2027, 1, 5);

  private static BigDecimal d(String value) {
    return new BigDecimal(value);
  }

  private static void refused(String message, Executable rule) {
    assertEquals(message, assertThrows(IllegalArgumentException.class, rule).getMessage());
  }

  /** Every status as an action finds it: what it becomes, or how it is refused. */
  private static Map<Status, String> moves(Function<Status, Status> action) {
    Map<Status, String> moves = new EnumMap<>(Status.class);
    for (var current : Status.values()) {
      try {
        moves.put(current, action.apply(current).wire());
      } catch (IllegalArgumentException e) {
        moves.put(current, e.getMessage());
      }
    }
    return moves;
  }

  // R1
  @Test
  void aPurchaseOrderIsADraftOrOrderedOrClosedOrCancelled() {
    assertEquals(
        List.of("draft", "ordered", "closed", "cancelled"),
        Arrays.stream(Status.values()).map(Status::wire).toList());
  }

  // R1
  @Test
  void onlyADraftIsOrdered() {
    assertEquals(
        Map.of(
            Status.DRAFT, "ordered",
            Status.ORDERED, "This purchase order is now ordered",
            Status.CLOSED, "This purchase order is now closed",
            Status.CANCELLED, "This purchase order is now cancelled"),
        moves(PurchaseRules::ordered));
  }

  // R1
  @Test
  void onlyAnOrderedOneIsClosed() {
    assertEquals(
        Map.of(
            Status.DRAFT, "This purchase order is now draft",
            Status.ORDERED, "closed",
            Status.CLOSED, "This purchase order is now closed",
            Status.CANCELLED, "This purchase order is now cancelled"),
        moves(PurchaseRules::closed));
  }

  // R1
  @Test
  void aDraftAndAnOrderedOneAreCancelled() {
    assertEquals(
        Map.of(
            Status.DRAFT, "cancelled",
            Status.ORDERED, "cancelled",
            Status.CLOSED, "This purchase order is now closed",
            Status.CANCELLED, "This purchase order is now cancelled"),
        moves(current -> PurchaseRules.cancelled(current, false)));
  }

  // R4
  @Test
  void whatSomethingWasReceivedOfIsClosedAndNotCancelled() {
    assertEquals(
        Map.of(
            Status.DRAFT, "cancelled",
            Status.ORDERED, "Goods were received: close it instead",
            Status.CLOSED, "This purchase order is now closed",
            Status.CANCELLED, "This purchase order is now cancelled"),
        moves(current -> PurchaseRules.cancelled(current, true)));
  }

  // R2
  @Test
  void aQuantityIsAboveNothingWithUpToThreeDecimalsAndWholeForAWholeUnit() {
    assertEquals(d("0.001"), PurchaseRules.quantity(d("0.001"), FRACTIONAL));
    assertEquals(d("9999"), PurchaseRules.quantity(d("9999"), WHOLE));
    assertEquals(d("10.000"), PurchaseRules.quantity(d("10.000"), WHOLE));
    for (String none : new String[] {"0", "-1", "0.0001", "-1e400"})
      refused("Use at least 0.001", () -> PurchaseRules.quantity(d(none), FRACTIONAL));
    for (String over : new String[] {"9999.001", "10000", "1e400"})
      refused("Use at most 9999", () -> PurchaseRules.quantity(d(over), FRACTIONAL));
    refused("Use up to 3 decimal places", () -> PurchaseRules.quantity(d("1.0001"), FRACTIONAL));
    refused("Use a whole number", () -> PurchaseRules.quantity(d("1.5"), WHOLE));
  }

  // R2
  @Test
  void aUnitContainsOneToAThousandAndTheBaseUnitOne() {
    assertEquals(1, PurchaseRules.contains(1, BIGGER));
    assertEquals(1000, PurchaseRules.contains(1000, BIGGER));
    assertEquals(1, PurchaseRules.contains(1, BASE));
    for (int outside : new int[] {-1, 0, 1001})
      refused(
          "Use a whole number from 1 to 1000", () -> PurchaseRules.contains(outside, BIGGER));
    refused("Use 1: this is the product's base unit", () -> PurchaseRules.contains(2, BASE));
  }

  // R2
  @Test
  void aCostIsNothingOrMoreAndNeverRounded() {
    assertEquals(d("0.00"), PurchaseRules.cost(d("0")));
    assertEquals(d("0.00"), PurchaseRules.cost(d("0e-100000")));
    assertEquals(d("1250.50"), PurchaseRules.cost(d("1250.5")));
    assertEquals(d("9999999999.99"), PurchaseRules.cost(d("9999999999.99")));
    refused("Use 0 or more", () -> PurchaseRules.cost(d("-0.01")));
    refused("Use up to 2 decimal places", () -> PurchaseRules.cost(d("0.001")));
    for (String over : new String[] {"10000000000", "1e400"})
      refused("Use at most 9999999999.99", () -> PurchaseRules.cost(d(over)));
  }

  // R2: written out, this cost has 50,000,000 decimals, which takes half a minute to work out
  @Test
  void aCostOfFarTooManyDecimalsIsRefusedWithoutWritingThemOut() {
    assertTimeoutPreemptively(
        Duration.ofSeconds(5),
        () ->
            refused(
                "Use up to 2 decimal places", () -> PurchaseRules.cost(d("1e-50000000"))));
  }

  // R2
  @Test
  void aLineRoundsHalfUpToCentavosAndMayComeToNothing() {
    assertEquals(d("0.13"), PurchaseRules.lineTotal(d("0.05"), d("2.5")));
    assertEquals(d("33.33"), PurchaseRules.lineTotal(d("99.99"), d("0.3333")));
    assertEquals(d("0.00"), PurchaseRules.lineTotal(d("0.00"), d("9999")));
  }

  // R2
  @Test
  void aTotalIsTheSumOfItsLinesUpToWhatMoneyHolds() {
    assertEquals(d("30.03"), PurchaseRules.total(List.of(d("10.01"), d("20.02"))));
    assertEquals(
        d("9999999999.99"), PurchaseRules.total(List.of(d("9999999999.98"), d("0.01"))));
    refused(
        "The total is above 9999999999.99",
        () -> PurchaseRules.total(List.of(d("9999999999.99"), d("0.01"))));
  }

  // R2
  @Test
  void theDayExpectedIsNoneOrFromAYearBeforeTodayToTwoYearsAfter() {
    assertNull(PurchaseRules.expected(null, TODAY));
    for (String inside : new String[] {"2026-01-05", "2027-01-05", "2029-01-05"})
      assertEquals(
          LocalDate.parse(inside), PurchaseRules.expected(LocalDate.parse(inside), TODAY));
    for (var outside :
        List.of(
            LocalDate.of(2026, 1, 4),
            LocalDate.of(2029, 1, 6),
            LocalDate.of(10000, 1, 1),
            LocalDate.MIN,
            LocalDate.MAX))
      refused("Check the year", () -> PurchaseRules.expected(outside, TODAY));
  }

  // Plan PI14, P6
  @Test
  void onlyADraftIsEditedAndItStaysOne() {
    assertEquals(Status.DRAFT, PurchaseRules.edited(Status.DRAFT));
    for (Status late : new Status[] {Status.ORDERED, Status.CLOSED, Status.CANCELLED})
      assertEquals(
          "This purchase order is now " + late.wire(),
          assertThrows(IllegalArgumentException.class, () -> PurchaseRules.edited(late))
              .getMessage());
  }

  private static Arrived arrived(String ordered, String received) {
    return new Arrived(d(ordered), d(received));
  }

  // Plan PI14, R3
  @Test
  void whatIsStillToComeIsNeverLessThanNothing() {
    assertEquals(0, d("250").compareTo(PurchaseRules.outstanding(d("250.000"), d("0"))));
    assertEquals(0, d("149.5").compareTo(PurchaseRules.outstanding(d("250"), d("100.5"))));
    for (String enough : new String[] {"250", "250.000", "262"})
      assertEquals(
          0, BigDecimal.ZERO.compareTo(PurchaseRules.outstanding(d("250"), d(enough))), enough);
  }

  // Plan PI14, R3
  @Test
  void aPurchaseOrderIsReceivedNotAtAllInPartOrInFull() {
    assertEquals(
        List.of("none", "partly", "fully"),
        Arrays.stream(Progress.values()).map(Progress::wire).toList());
    assertEquals(
        Progress.NONE, PurchaseRules.progress(List.of(arrived("250", "0"), arrived("5", "0"))));
    for (var partly :
        List.of(
            List.of(arrived("250", "100")),
            List.of(arrived("250", "250"), arrived("5", "0")),
            List.of(arrived("250", "900"), arrived("5", "4.999"))))
      assertEquals(Progress.PARTLY, PurchaseRules.progress(partly), partly.toString());
    for (var fully :
        List.of(
            List.of(arrived("250.000", "250")),
            List.of(arrived("250", "262"), arrived("5", "5"))))
      assertEquals(Progress.FULLY, PurchaseRules.progress(fully), fully.toString());
  }

  // Plan PI14, R3
  @Test
  void onlyAnOrderedOneIsReceivedAndTheLastOfItClosesIt() {
    for (boolean complete : new boolean[] {false, true})
      assertEquals(
          Map.of(
              Status.DRAFT, "This purchase order is now draft",
              Status.ORDERED, complete ? "closed" : "ordered",
              Status.CLOSED, "This purchase order is now closed",
              Status.CANCELLED, "This purchase order is now cancelled"),
          moves(current -> PurchaseRules.received(current, complete)));
  }
}
