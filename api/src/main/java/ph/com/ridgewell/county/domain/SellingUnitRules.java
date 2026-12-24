package ph.com.ridgewell.county.domain;

/** The rules of the units one product is sold by: how much a bigger unit contains, and how many. */
public final class SellingUnitRules {
  private SellingUnitRules() {}

  /** Least and most of the base unit a bigger unit contains, a whole number. */
  public static final int MIN_CONTAINS = 2;

  public static final int MAX_CONTAINS = 1000;

  /** Most selling units a product has, its base unit and retired ones included. */
  public static final int MAX_PER_PRODUCT = 5;

  /** The same for each variant of a product. */
  public static final int MAX_PER_VARIANT = 5;

  /**
   * Whether a unit can be a bigger unit of a base unit: half a box of 25 pieces is 12.5 pieces,
   * which a whole base unit refuses, so one that takes fractions needs a base unit that does.
   */
  public static boolean fractionsFit(boolean baseFractional, boolean unitFractional) {
    return baseFractional || !unitFractional;
  }
}
