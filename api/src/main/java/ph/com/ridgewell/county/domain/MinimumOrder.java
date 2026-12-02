package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;

/**
 * A product's minimum order per reseller per delivery date (PD9). A minimum of 0 is none. The
 * comparison is exact: nothing is rounded.
 */
public final class MinimumOrder {
  private MinimumOrder() {}

  public static boolean met(BigDecimal minimum, BigDecimal alreadyOrdered, BigDecimal quantity) {
    return minimum.signum() == 0 || alreadyOrdered.add(quantity).compareTo(minimum) >= 0;
  }
}
