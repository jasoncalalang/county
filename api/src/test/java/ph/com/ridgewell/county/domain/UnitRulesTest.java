package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** Which quantities a unit takes (ADR 0017). */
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
}
