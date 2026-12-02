package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;

/** A product's minimum order per reseller per delivery date (PD9). */
public final class MinimumOrder {
  private MinimumOrder() {}

  public static boolean met(BigDecimal minimum, BigDecimal alreadyOrdered, BigDecimal quantity) {
    throw new UnsupportedOperationException();
  }
}
