package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;

/** The rules of a business's own units (ADR 0017): which quantities a unit takes. */
public final class UnitRules {
  private UnitRules() {}

  /** Most units a business has, retired ones included. */
  public static final int MAX_UNITS = 50;

  /** Whether a unit takes this quantity: a whole number, or any when the unit takes fractions. */
  public static boolean allows(boolean fractional, BigDecimal quantity) {
    return fractional || quantity.stripTrailingZeros().scale() <= 0;
  }

  /**
   * What the {@code unit} columns of the previous release hold for a unit, or for a line in it: the
   * code of a unit every business started with, else the code that takes the same quantities. That
   * release judges a quantity by the code alone, so whether it takes fractions comes first.
   */
  public static String legacyCode(String code, boolean fractional) {
    if (fractional) return "kg";
    return "pack".equals(code) ? code : "pc";
  }
}
