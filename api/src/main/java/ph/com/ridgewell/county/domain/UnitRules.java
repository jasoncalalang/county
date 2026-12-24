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
}
