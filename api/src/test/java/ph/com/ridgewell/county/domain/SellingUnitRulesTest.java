package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** What a bigger unit of a variant may contain, and which units may be one (plan PI9, D2). */
class SellingUnitRulesTest {
  private static boolean fits(int contains) {
    return contains >= SellingUnitRules.MIN_CONTAINS && contains <= SellingUnitRules.MAX_CONTAINS;
  }

  @Test
  void aBiggerUnitContainsTwoToAThousandOfTheBaseUnit() {
    assertTrue(fits(2), "2");
    assertTrue(fits(1000), "1000");
    assertFalse(fits(1), "1");
    assertFalse(fits(1001), "1001");
  }

  @Test
  void aVariantIsSoldByAtMostFiveUnits() {
    assertEquals(5, SellingUnitRules.MAX_PER_VARIANT);
  }

  @Test
  void onlyAFractionalUnitOverAWholeBaseDoesNotFit() {
    assertFalse(SellingUnitRules.fractionsFit(false, true), "half a box of 25 pieces");
    assertTrue(SellingUnitRules.fractionsFit(false, false), "a case of packs");
    assertTrue(SellingUnitRules.fractionsFit(true, false), "a sack of kilos");
    assertTrue(SellingUnitRules.fractionsFit(true, true), "a fractional unit of kilos");
  }

  // PI13, A3
  @Test
  void aPriceOfNothingIsNoPrice() {
    assertTrue(SellingUnitRules.unpriced(BigDecimal.ZERO), "0");
    assertTrue(SellingUnitRules.unpriced(new BigDecimal("0.00")), "0.00, as it is stored");
    assertFalse(SellingUnitRules.unpriced(new BigDecimal("0.01")), "0.01");
  }
}
