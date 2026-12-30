package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.RecipeRules.Share;

/** How much of an ingredient what is made takes (plan PI13, A1 and A2). */
class RecipeRulesTest {
  private static final boolean KILO = true;
  private static final boolean PIECE = false;

  private static BigDecimal d(String value) {
    return new BigDecimal(value);
  }

  private static Share share(String quantity, String made, String yield) {
    return new Share(d(quantity), d(made), d(yield));
  }

  private static void assertNeeded(String expected, Share share, boolean fractional) {
    assertPlain(
        expected,
        RecipeRules.needed(share.quantity(), share.made(), share.yield(), fractional));
  }

  private static void assertPlain(String expected, BigDecimal actual) {
    assertEquals(expected, Quantity.wire(actual).toPlainString());
  }

  // A1
  @Test
  void twiceTheYieldTakesTwiceTheBatch() {
    assertNeeded("20", share("10", "96", "48"), KILO);
    assertNeeded("3", share("1.5", "96", "48"), KILO);
    assertNeeded("100", share("50", "96", "48"), PIECE);
  }

  // A1
  @Test
  void aPartOfABatchIsRoundedHalfUpToAGramAndAWholeUnitUpToTheNext() {
    assertNeeded("10.417", share("10", "50", "48"), KILO);
    assertNeeded("53", share("50", "50", "48"), PIECE);
    assertNeeded("0.333", share("1", "1", "3"), KILO);
    assertNeeded("0.667", share("1", "2", "3"), KILO);
    assertNeeded("0.001", share("0.001", "1", "2"), KILO);
  }

  // A1
  @Test
  void aNeedThatIsAlreadyAWholeNumberIsNotRaised() {
    assertNeeded("2", share("1", "6", "3"), PIECE);
    assertNeeded("50", share("50", "48.000", "48"), PIECE);
  }

  // A1
  @Test
  void aHugeExponentIsRefusedAndThatOfAZeroIsDropped() {
    assertThrows(
        IllegalArgumentException.class,
        () -> RecipeRules.needed(d("1e400"), d("1"), d("1"), KILO));
    assertThrows(
        IllegalArgumentException.class,
        () -> RecipeRules.needed(d("1"), d("1e400"), d("1"), KILO));
    assertThrows(
        IllegalArgumentException.class,
        () -> RecipeRules.needed(d("1"), d("1"), d("1e400"), KILO));
    assertEquals("0", RecipeRules.needed(d("1"), d("0e-100000"), d("1"), PIECE).toPlainString());
    assertEquals("0", RecipeRules.needed(d("1"), d("0e+100000"), d("1"), PIECE).toPlainString());
  }

  // A2
  @Test
  void theRowsThatShareAnIngredientAreAddedBeforeTheyAreRounded() {
    assertPlain(
        "2", RecipeRules.needed(List.of(share("1", "2", "3"), share("1", "4", "3")), PIECE));
    assertPlain(
        "2.5", RecipeRules.needed(List.of(share("1", "3", "2"), share("3", "7", "21")), KILO));
    assertPlain(
        "0.452", RecipeRules.needed(List.of(share("1", "1", "6"), share("2", "1", "7")), KILO));
  }

  // A2
  @Test
  void nothingToMakeNeedsNothing() {
    assertPlain("0", RecipeRules.needed(List.of(), KILO));
  }

  // A2
  @Test
  void theLargestRecipeOfTheLargestDayIsStillAFigure() {
    assertNeeded("99999999980000000.001", share("9999999.999", "9999999.999", "0.001"), KILO);
    assertPlain(
        "199999999960000000.002",
        RecipeRules.needed(
            List.of(
                share("9999999.999", "9999999.999", "0.001"),
                share("9999999.999", "9999999.999", "0.001")),
            KILO));
  }

  // A2
  @Test
  void whatIsShortIsWhatTheUsableStockDoesNotCover() {
    assertPlain("5", RecipeRules.shortBy(d("20"), d("15")));
    assertPlain("0", RecipeRules.shortBy(d("20"), d("20.000")));
    assertPlain("0", RecipeRules.shortBy(d("20"), d("25")));
    assertPlain("23", RecipeRules.shortBy(d("20"), d("-3")));
  }
}
