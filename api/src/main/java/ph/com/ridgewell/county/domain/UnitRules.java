package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;

/** The rules of a business's own units (ADR 0017): which quantities a unit takes. */
public final class UnitRules {
  private UnitRules() {}

  /** Whether a unit takes this quantity: a whole number, or any when the unit takes fractions. */
  public static boolean allows(boolean fractional, BigDecimal quantity) {
    throw new UnsupportedOperationException();
  }

  /** What the previous release's {@code unit} column holds for a unit: its own code, if it has one. */
  public static String legacyCode(String code, boolean fractional) {
    throw new UnsupportedOperationException();
  }
}
