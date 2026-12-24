package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** Which quantities a unit takes (ADR 0017), and the code the previous release reads for it. */
class UnitRulesTest {
  private static final boolean WHOLE = false;
  private static final boolean FRACTIONAL = true;

  @Test
  void aFractionalUnitTakesFractions() {
    for (String quantity : new String[] {"0.001", "1.5", "2"})
      assertTrue(UnitRules.allows(FRACTIONAL, new BigDecimal(quantity)), quantity);
  }

  @Test
  void aWholeUnitTakesWholeNumbersOnly() {
    for (String quantity : new String[] {"2", "2.000", "1E+3", "0"})
      assertTrue(UnitRules.allows(WHOLE, new BigDecimal(quantity)), quantity);
    for (String quantity : new String[] {"1.5", "0.001"})
      assertFalse(UnitRules.allows(WHOLE, new BigDecimal(quantity)), quantity);
  }

  @Test
  void theLegacyCodeIsTheSeededUnitsOwn() {
    assertEquals("pack", UnitRules.legacyCode("pack", WHOLE));
    assertEquals("kg", UnitRules.legacyCode("kg", FRACTIONAL));
    assertEquals("pc", UnitRules.legacyCode("pc", WHOLE));
  }

  @Test
  void theLegacyCodeOfAnyOtherUnitKeepsWhetherItTakesFractions() {
    assertEquals("kg", UnitRules.legacyCode(null, FRACTIONAL));
    assertEquals("pc", UnitRules.legacyCode(null, WHOLE));
  }

  /** A line of before units, in kg, of a product that has been sold by the pack since. */
  @Test
  void theLegacyCodeOfALineKeepsWhetherItTookFractionsWhateverItsUnitIsNow() {
    assertEquals("kg", UnitRules.legacyCode("pack", FRACTIONAL));
    assertEquals("pc", UnitRules.legacyCode("kg", WHOLE));
  }
}
