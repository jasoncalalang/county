package ph.com.ridgewell.county.domain;

/** The rules of the units one product is sold by: how much a bigger unit contains, and how many. */
public final class SellingUnitRules {
  private SellingUnitRules() {}

  /** Least and most of the base unit a bigger unit contains, a whole number. */
  public static final int MIN_CONTAINS = 0;

  public static final int MAX_CONTAINS = 0;

  /** Most selling units a product has, its base unit and retired ones included. */
  public static final int MAX_PER_PRODUCT = 0;

  public static boolean fractionsFit(boolean baseFractional, boolean unitFractional) {
    throw new UnsupportedOperationException();
  }
}
