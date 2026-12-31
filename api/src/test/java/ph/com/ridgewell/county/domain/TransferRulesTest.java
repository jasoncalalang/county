package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.TransferRules.Bucket;

/** What a transfer may say (plan PI15, C-R1). */
class TransferRulesTest {
  private static final boolean WHOLE = false;
  private static final boolean FRACTIONAL = true;

  private static BigDecimal d(String value) {
    return new BigDecimal(value);
  }

  private static List<Long> ids(int from, int count) {
    return LongStream.range(from, from + count).boxed().toList();
  }

  private static Map<String, String> refused(List<Long> variants, List<Long> lots) {
    try {
      TransferRules.checkLines(variants, lots);
    } catch (Refusal refusal) {
      return refusal.errors();
    } catch (UnsupportedOperationException stub) {
      return fail("the lines are not checked");
    }
    return Map.of();
  }

  @Test
  void aTransferHasFromOneToFiftyLinesOfVariantsAndLotsTogether() {
    assertEquals(Map.of("lines", "Add at least one line"), refused(List.of(), List.of()));
    assertEquals(Map.of(), refused(ids(1, 1), List.of()));
    assertEquals(Map.of(), refused(List.of(), ids(1, 1)));
    assertEquals(Map.of(), refused(ids(1, 30), ids(1, 20)));
    for (int variants : new int[] {0, 31, 51})
      assertEquals(
          Map.of("lines", "Use at most 50 lines"),
          refused(ids(1, variants), ids(1, 51 - variants)));
  }

  @Test
  void aTransferNamesWhatItTakesFromOnce() {
    assertEquals(
        Map.of("lines[2].variantId", "This item is already on another line"),
        refused(List.of(7L, 8L, 7L), List.of(7L)));
    assertEquals(
        Map.of("lotLines[1].lotId", "This lot is already on another line"),
        refused(List.of(7L), List.of(9L, 9L)));
  }

  private static String taken(String quantity, boolean fractional, Bucket from, String there) {
    try {
      return TransferRules.taken(d(quantity), fractional, from, d(there)).toPlainString();
    } catch (IllegalArgumentException refusal) {
      return refusal.getMessage();
    } catch (UnsupportedOperationException stub) {
      return fail("the quantity is not checked");
    }
  }

  @Test
  void aLineTakesAQuantityAPersonMayTypeInTheUnitOfWhatItIsOf() {
    String much = "99999999";
    assertEquals("Use at least 0.001", taken("0", FRACTIONAL, Bucket.ON_HAND, much));
    assertEquals("Use at least 0.001", taken("-1", WHOLE, Bucket.LOT, much));
    assertEquals("Use up to 3 decimal places", taken("1.0001", FRACTIONAL, Bucket.LOT, much));
    assertEquals("Use at most 9999999.999", taken("10000000", WHOLE, Bucket.ON_HAND, much));
    assertEquals("Use at most 9999999.999", taken("1e400", WHOLE, Bucket.ON_HAND, much));
    assertEquals("Use a whole number", taken("1.5", WHOLE, Bucket.WITHOUT_LOT, much));
    assertEquals("9999999.999", taken("9999999.999", FRACTIONAL, Bucket.ON_HAND, much));
    assertEquals("0.001", taken("0.001", FRACTIONAL, Bucket.ON_HAND, much));
  }

  @Test
  void aLineTakesAllThereIsAndNoMore() {
    for (Bucket from : Bucket.values()) assertEquals("3", taken("3", WHOLE, from, "3.000"));
    assertEquals(
        "Only 3 on hand: count the stock instead", taken("4", WHOLE, Bucket.ON_HAND, "3.000"));
    assertEquals(
        "Only 2.5 without a lot: move its lots, or count",
        taken("4", FRACTIONAL, Bucket.WITHOUT_LOT, "2.500"));
    assertEquals("Only 3 in this lot: count it instead", taken("4", WHOLE, Bucket.LOT, "3"));
    assertEquals(
        "Nothing on hand: count the stock instead", taken("1", WHOLE, Bucket.ON_HAND, "-2"));
  }
}
