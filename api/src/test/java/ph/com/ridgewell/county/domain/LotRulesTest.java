package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.LotRules.Identity;
import ph.com.ridgewell.county.domain.LotRules.Lot;
import ph.com.ridgewell.county.domain.LotRules.Picked;
import ph.com.ridgewell.county.domain.LotRules.Taken;

/** Lots and expiry (plan PI12, R1 to R4). */
class LotRulesTest {
  private static final LocalDate TODAY = LocalDate.of(2027, 2, 14);

  private static BigDecimal d(String value) {
    return new BigDecimal(value);
  }

  private static LocalDate feb(int day) {
    return LocalDate.of(2027, 2, day);
  }

  // R1
  @Test
  void aLotIsGoodOnItsLastDayAndExpiredFromTheNext() {
    assertTrue(LotRules.expired(feb(13), TODAY));
    assertFalse(LotRules.expired(feb(14), TODAY));
    assertFalse(LotRules.expired(feb(15), TODAY));
    assertFalse(LotRules.expired(null, TODAY), "no date never expires");
  }

  // S2, and R4 of the plan, whose half of it this is
  @Test
  void theDaysLeftOfALotEndAtItsLastDay() {
    assertEquals(1, LotRules.daysLeft(feb(15), TODAY));
    assertEquals(0, LotRules.daysLeft(feb(14), TODAY));
    assertEquals(-1, LotRules.daysLeft(feb(13), TODAY));
    assertEquals(365, LotRules.daysLeft(LocalDate.of(2028, 2, 14), TODAY));
    assertNull(LotRules.daysLeft(null, TODAY));
  }

  // R4
  @Test
  void theExpiringListLooksAWeekOrOneTwoOrThreeMonthsAheadAndAMonthFirst() {
    assertEquals(List.of(7, 30, 60, 90), LotRules.DAYS);
    assertEquals(30, LotRules.DEFAULT_DAYS);
  }

  private static Lot lot(long id, LocalDate expiresOn, String onHand) {
    return new Lot(id, expiresOn, d(onHand));
  }

  private static Taken taken(long id, String quantity) {
    return new Taken(id, d(quantity));
  }

  // R2
  @Test
  void theLotThatExpiresFirstIsTakenFirstAndThenTheOlderOfTwoOnOneDate() {
    assertEquals(
        new Picked(List.of(taken(9, "2"), taken(3, "3")), d("0")),
        LotRules.pick(
            List.of(lot(7, feb(20), "5"), lot(3, feb(20), "5"), lot(9, feb(15), "2")),
            d("5"),
            TODAY));
  }

  // R2
  @Test
  void anExpiredLotAndAnEmptyOneArePassedOverAndAnUndatedOneComesLast() {
    assertEquals(
        new Picked(List.of(taken(4, "1"), taken(5, "6"), taken(1, "0.5")), d("0.0")),
        LotRules.pick(
            List.of(
                lot(1, null, "2"),
                lot(2, feb(13), "50"),
                lot(3, feb(15), "0"),
                lot(4, feb(14), "1"),
                lot(5, feb(28), "6")),
            d("7.5"),
            TODAY));
  }

  // R2
  @Test
  void whatTheLotsDoNotCoverIsLeftForTheGoodsWithoutALot() {
    var picked = LotRules.pick(List.of(lot(1, feb(15), "3"), lot(2, null, "4")), d("12"), TODAY);
    assertEquals(new Picked(List.of(taken(1, "3"), taken(2, "4")), d("5")), picked);
    assertEquals(new Picked(List.of(), d("12")), LotRules.pick(List.of(), d("12"), TODAY));
  }

  private static void refused(
      String field, String message, String code, LocalDate expiresOn) {
    var refusal =
        assertThrows(Refusal.class, () -> LotRules.identity(code, expiresOn, TODAY));
    assertEquals(Refusal.Kind.INVALID, refusal.kind());
    assertEquals(Map.of(field, message), refusal.errors());
  }

  // R3
  @Test
  void aLotHasACodeOrADateOrBothAndTheCodeIsTrimmed() {
    assertEquals(new Identity("A1", feb(20)), LotRules.identity(" A1 ", feb(20), TODAY));
    assertEquals(new Identity("A1", null), LotRules.identity("A1", null, TODAY));
    assertEquals(new Identity("", feb(20)), LotRules.identity(null, feb(20), TODAY));
    assertEquals(new Identity("", feb(1)), LotRules.identity("  ", feb(1), TODAY), "a past date");
    for (String none : new String[] {null, "", "   "})
      refused("code", "Give a lot code or an expiry date", none, null);
  }

  // R3, T15
  @Test
  void aCodeIsTrimmedOfEverySpaceNobodySees() {
    for (String unseen : List.of("\u00a0", "\u202f", "\u3000", "\u200b", "\ufeff", " \u00a0\t")) {
      String name = unseen.codePoints().mapToObj(Integer::toHexString).toList().toString();
      assertEquals("A1", LotRules.identity("A1" + unseen, null, TODAY).code(), name);
      assertEquals("A1", LotRules.identity(unseen + "A1", null, TODAY).code(), name);
      assertEquals(new Identity("", feb(20)), LotRules.identity(unseen, feb(20), TODAY), name);
      refused("code", "Give a lot code or an expiry date", unseen, null);
    }
    assertEquals(
        "A\u00a01", LotRules.identity("A\u00a01", null, TODAY).code(), "one inside a code stays");
  }

  // R3
  @Test
  void aCodeAndADateHaveBounds() {
    String longest = "x".repeat(40);
    assertEquals(new Identity(longest, null), LotRules.identity(longest, null, TODAY));
    refused("code", "Use at most 40 characters", longest + "x", null);
    refused("expiresOn", "Check the year", "A1", LocalDate.of(1999, 12, 31));
    refused("expiresOn", "Check the year", "A1", LocalDate.of(2037, 2, 15));
    for (LocalDate edge : List.of(LocalDate.of(2000, 1, 1), LocalDate.of(2037, 2, 14)))
      assertDoesNotThrow(() -> LotRules.identity("A1", edge, TODAY), edge::toString);
  }
}
