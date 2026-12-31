package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.BranchRules.CloseBlock;

/** Plan PI15, B-R1. */
class BranchRulesTest {
  private static String name(String submitted) {
    return assertDoesNotThrow(() -> BranchRules.name(submitted));
  }

  private static String refused(String submitted) {
    return assertThrows(IllegalArgumentException.class, () -> BranchRules.name(submitted))
        .getMessage();
  }

  private static Optional<CloseBlock> block(
      boolean first, long resellers, long orders, long purchases, long buckets) {
    return assertDoesNotThrow(
        () -> BranchRules.closeBlock(first, resellers, orders, purchases, buckets));
  }

  @Test
  void aNameIsTrimmedAndHasFortyCharactersAtMost() {
    assertEquals("Cebu", name("  Cebu "));
    assertEquals("x".repeat(40), name(" " + "x".repeat(40) + " "));
    assertEquals("Use at most 40 characters", refused("x".repeat(41)));
  }

  @Test
  void aNameWithNothingToSeeInItIsNone() {
    for (String blank : List.of("", "   ", "\t", "\u00a0", "\u200b", "\u200b \u00a0"))
      assertEquals("Enter a name", refused(blank));
  }

  @Test
  void anEmptyBranchCanClose() {
    assertEquals(Optional.empty(), block(false, 0, 0, 0, 0));
  }

  @Test
  void theFirstThingInTheWayIsNamed() {
    assertEquals(Optional.of(CloseBlock.FIRST), block(true, 1, 1, 1, 1));
    assertEquals(Optional.of(CloseBlock.FIRST), block(true, 0, 0, 0, 0));
    assertEquals(Optional.of(CloseBlock.RESELLERS), block(false, 2, 1, 1, 1));
    assertEquals(Optional.of(CloseBlock.OPEN_ORDERS), block(false, 0, 2, 1, 1));
    assertEquals(Optional.of(CloseBlock.PURCHASE_ORDERS), block(false, 0, 0, 2, 1));
    assertEquals(Optional.of(CloseBlock.STOCK), block(false, 0, 0, 0, 2));
  }

  @Test
  void eachSaysWhatToDoFirst() {
    for (CloseBlock block : CloseBlock.values()) assertFalse(block.sentence().isEmpty());
    assertEquals("The first branch is always open", CloseBlock.FIRST.sentence());
    assertEquals(
        "This branch still has resellers: move them to another branch first",
        CloseBlock.RESELLERS.sentence());
    assertEquals(
        "This branch still has open orders: deliver or cancel them first",
        CloseBlock.OPEN_ORDERS.sentence());
    assertEquals(
        "This branch still has open purchase orders: close or cancel them first",
        CloseBlock.PURCHASE_ORDERS.sentence());
    assertEquals(
        "This branch still has stock: bring every count and every lot to 0 first",
        CloseBlock.STOCK.sentence());
  }

  @Test
  void aBusinessHasTenOpenBranchesAndTwentyInAllAtMost() {
    assertEquals(10, BranchRules.MAX_OPEN);
    assertEquals(20, BranchRules.MAX_ALL);
    assertEquals(40, BranchRules.NAME_MAX);
  }
}
