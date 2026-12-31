package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.StockRules.Reason;
import ph.com.ridgewell.county.domain.StockRules.Short;
import ph.com.ridgewell.county.domain.StockRules.Shortage;
import ph.com.ridgewell.county.domain.StockRules.Wanted;

/** Stock on hand (plan PI11, R1 to R4). */
class StockRulesTest {
  private static final boolean WHOLE = false;
  private static final boolean FRACTIONAL = true;

  private static BigDecimal d(String value) {
    return new BigDecimal(value);
  }

  // R1
  @Test
  void sixReasonsAreGivenByHandAndEachHasOneDirection() {
    assertEquals(
        List.of(
            "opening", "count", "received", "returned", "damaged", "spoiled", "lost", "own_use",
            "delivered", "lotted", "produced", "used", "transfer_out", "transfer_in"),
        Arrays.stream(Reason.values()).map(Reason::wire).toList());
    assertEquals(
        List.of(
            Reason.RECEIVED,
            Reason.RETURNED,
            Reason.DAMAGED,
            Reason.SPOILED,
            Reason.LOST,
            Reason.OWN_USE),
        Arrays.stream(Reason.values()).filter(Reason::byHand).toList());
    assertEquals(
        List.of(Reason.RECEIVED, Reason.RETURNED),
        Arrays.stream(Reason.values()).filter(Reason::byHand).filter(Reason::adds).toList());
  }

  // Plan PI13, B1
  @Test
  void whatWasMadeIsAddedAndWhatWentInIsRemovedAndOnlyTheSystemSaysSo() {
    assertEquals(
        List.of("produced 5 false", "used -5 false"),
        Arrays.stream(Reason.values())
            .filter(reason -> List.of("produced", "used").contains(reason.wire()))
            .map(reason -> reason.wire() + " " + reason.change(d("5")) + " " + reason.byHand())
            .toList());
  }

  // Plan PI15, C-R1
  @Test
  void whatLeavesABranchIsRemovedAndWhatArrivesIsAddedAndOnlyTheSystemSaysSo() {
    assertEquals(
        List.of("transfer_out -5 false", "transfer_in 5 false"),
        Arrays.stream(Reason.values())
            .filter(reason -> reason.wire().startsWith("transfer_"))
            .map(reason -> reason.wire() + " " + reason.change(d("5")) + " " + reason.byHand())
            .toList());
    for (String text : List.of("transfer_out", "transfer_in"))
      assertEquals(Optional.empty(), Reason.byHand(text));
  }

  // R1
  @Test
  void aRequestNamesOnlyAReasonGivenByHand() {
    for (Reason reason : Reason.values())
      assertEquals(
          reason.byHand() ? Optional.of(reason) : Optional.empty(), Reason.byHand(reason.wire()));
    for (String other : new String[] {"correction", "", "RECEIVED", " received", "own use"})
      assertEquals(Optional.empty(), Reason.byHand(other), other);
  }

  // R2
  @Test
  void availableIsWhatIsOnHandLessWhatIsPromisedAndMayBeNegative() {
    assertEquals(d("7"), StockRules.available(d("12"), d("0"), d("5")));
    assertEquals(d("-4.5"), StockRules.available(d("0.5"), d("0"), d("5")));
  }

  // Plan PI12, R4
  @Test
  void whatIsExpiredIsOnHandAndNotAvailable() {
    assertEquals(d("10"), StockRules.available(d("20"), d("4"), d("6")));
    assertEquals(d("-1.5"), StockRules.available(d("2.5"), d("2.5"), d("1.5")));
    assertTrue(
        StockRules.low(true, true, true, d("10"), StockRules.available(d("20"), d("4"), d("6"))));
    assertFalse(
        StockRules.low(true, true, true, d("10"), StockRules.available(d("20"), d("0"), d("6"))));
  }

  // R2
  @Test
  void lowIsAtOrUnderTheReorderPointOfSomethingTrackedAndOnSale() {
    assertTrue(StockRules.low(true, true, true, d("5"), d("5.000")));
    assertTrue(StockRules.low(true, true, true, d("5"), d("-2")));
    assertTrue(StockRules.low(true, true, true, d("0"), d("0")));
    assertFalse(StockRules.low(true, true, true, d("5"), d("5.001")), "above the point");
    assertFalse(StockRules.low(true, true, true, null, d("0")), "no point");
    assertFalse(StockRules.low(true, true, false, d("5"), d("0")), "a retired variant");
    assertFalse(StockRules.low(true, false, true, d("5"), d("0")), "a product off sale");
    assertFalse(StockRules.low(false, true, true, d("5"), d("0")), "an untracked product");
  }

  private static Wanted pack(String quantity) {
    return new Wanted("Pack", 1, WHOLE, d(quantity));
  }

  private static Wanted crate(int crates) {
    return new Wanted("Case", 24, WHOLE, BigDecimal.valueOf(24L * crates));
  }

  private static void shortage(
      Short kind, String needed, String left, String unit, Optional<Shortage> found) {
    assertTrue(found.isPresent(), kind + " expected");
    assertEquals(kind, found.get().kind());
    assertEquals(0, d(needed).compareTo(found.get().needed()), "needed " + found.get().needed());
    assertEquals(0, d(left).compareTo(found.get().left()), "left " + found.get().left());
    assertEquals(unit, found.get().unit());
  }

  // R3
  @Test
  void nothingIsShortWhileTheLinesFitTogether() {
    assertEquals(Optional.empty(), StockRules.shortage(d("30"), List.of(pack("30.000")), "Pack"));
    assertEquals(
        Optional.empty(), StockRules.shortage(d("30"), List.of(crate(1), pack("6")), "Pack"));
  }

  // R3
  @Test
  void withNothingAvailableTheVariantIsOutOfStockHoweverManyLinesNameIt() {
    for (String available : new String[] {"0", "0.000", "-3"}) {
      shortage(
          Short.OUT_OF_STOCK, "1", "0", "Pack",
          StockRules.shortage(d(available), List.of(pack("1")), "Pack"));
      shortage(
          Short.OUT_OF_STOCK, "25", "0", "Pack",
          StockRules.shortage(d(available), List.of(crate(1), pack("1")), "Pack"));
    }
  }

  // R3
  @Test
  void oneLineIsToldWhatIsLeftInItsOwnUnitRoundedDown() {
    shortage(
        Short.SOME_LEFT, "11", "10", "Pack",
        StockRules.shortage(d("10"), List.of(pack("11")), "Pack"));
    shortage(
        Short.SOME_LEFT, "2", "1", "Case",
        StockRules.shortage(d("30"), List.of(crate(2)), "Pack"));
    shortage(
        Short.SOME_LEFT, "2.501", "2.5", "kg",
        StockRules.shortage(
            d("2.5"), List.of(new Wanted("kg", 1, FRACTIONAL, d("2.501"))), "kg"));
    // A sack of 3 kg that is sold in parts: a third of what is left, to three decimals.
    shortage(
        Short.SOME_LEFT, "2", "0.333", "Sack",
        StockRules.shortage(d("1"), List.of(new Wanted("Sack", 3, FRACTIONAL, d("6"))), "kg"));
  }

  // R3
  @Test
  void aUnitBiggerThanWhatIsLeftIsToldTheRestInTheBaseUnit() {
    shortage(
        Short.UNIT_TOO_BIG, "24", "23", "Pack",
        StockRules.shortage(d("23"), List.of(crate(1)), "Pack"));
  }

  // R3
  @Test
  void severalLinesAreToldWhatTheyNeedTogetherInTheBaseUnit() {
    shortage(
        Short.TOGETHER, "31", "30", "Pack",
        StockRules.shortage(d("30"), List.of(crate(1), pack("7")), "Pack"));
  }

  private static void refused(String why, String message, Runnable typed) {
    var refusal = assertThrows(IllegalArgumentException.class, typed::run, why);
    assertEquals(message, refusal.getMessage(), why);
  }

  // R4
  @Test
  void aQuantityIsAboveZeroBoundedAndWholeWhereTheUnitIs() {
    for (String fine : new String[] {"1", "12.000", "9999999", "1E+3"})
      assertEquals(d(fine), StockRules.quantity(d(fine), WHOLE));
    for (String fine : new String[] {"0.001", "2.5", "9999999.999", "1.5000"})
      assertEquals(d(fine), StockRules.quantity(d(fine), FRACTIONAL));
    for (boolean unit : new boolean[] {WHOLE, FRACTIONAL}) {
      refused("zero", "Use at least 0.001", () -> StockRules.quantity(d("0"), unit));
      refused("negative", "Use at least 0.001", () -> StockRules.quantity(d("-1"), unit));
      refused(
          "a fourth decimal", "Use up to 3 decimal places",
          () -> StockRules.quantity(d("1.0001"), unit));
      refused(
          "too much", "Use at most 9999999.999", () -> StockRules.quantity(d("10000000"), unit));
    }
    refused("a fraction", "Use a whole number", () -> StockRules.quantity(d("1.5"), WHOLE));
  }

  // R4
  @Test
  void aCountedTotalOrAReorderPointMayBeZero() {
    assertEquals(d("0"), StockRules.total(d("0"), WHOLE));
    assertEquals(d("2.5"), StockRules.total(d("2.5"), FRACTIONAL));
    refused("negative", "Use 0 or more", () -> StockRules.total(d("-0.001"), FRACTIONAL));
    refused("a fourth decimal", "Use up to 3 decimal places", () -> StockRules.total(d("0.0001"), FRACTIONAL));
    refused("too much", "Use at most 9999999.999", () -> StockRules.total(d("1e400"), WHOLE));
    refused("a fraction", "Use a whole number", () -> StockRules.total(d("0.5"), WHOLE));
  }

  // R4, T16: arithmetic on a zero of a million decimals writes out every one of them.
  @Test
  void aZeroIsPlainHoweverManyDecimalsItWasTypedWith() {
    for (String zero : new String[] {"0e-100000", "0e-1000000000", "-0e-9", "0e9", "0.000"})
      for (boolean unit : new boolean[] {WHOLE, FRACTIONAL})
        assertEquals(BigDecimal.ZERO, StockRules.total(d(zero), unit), zero);
  }

  // R4
  @Test
  void anAdjustmentStaysBetweenNothingAndTheMost() {
    assertEquals(d("22"), StockRules.adjusted(d("12"), Reason.RECEIVED, d("10")));
    assertEquals(d("13"), StockRules.adjusted(d("12"), Reason.RETURNED, d("1")));
    for (Reason reason : List.of(Reason.DAMAGED, Reason.SPOILED, Reason.LOST, Reason.OWN_USE))
      assertEquals(0, StockRules.adjusted(d("12"), reason, d("12")).signum(), reason.wire());
    assertEquals(StockRules.MAX, StockRules.adjusted(d("9999989.999"), Reason.RECEIVED, d("10")));
    refused(
        "an addition above the most", "On hand would be above 9999999.999",
        () -> StockRules.adjusted(d("9999990"), Reason.RECEIVED, d("10")));
    refused(
        "a removal below nothing", "Only 12 on hand: count the stock instead",
        () -> StockRules.adjusted(d("12.000"), Reason.LOST, d("12.001")));
    for (String none : new String[] {"0.000", "-3.000"})
      refused(
          "a removal from " + none, "Nothing on hand: count the stock instead",
          () -> StockRules.adjusted(d(none), Reason.LOST, d("1")));
    assertEquals(d("-2"), StockRules.adjusted(d("-5"), Reason.RECEIVED, d("3")));
  }
}
