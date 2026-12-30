package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/** What a recipe asks for: how much of an ingredient goes into what is made (plan PI13). */
public final class RecipeRules {
  private RecipeRules() {}

  /** Most ingredients a recipe has. */
  public static final int MAX_LINES = 30;

  /** Above what every order line of a day adds up to: a number past it is no quantity. */
  private static final BigDecimal LARGEST = new BigDecimal("1e18");

  /** What one variant to make takes of an ingredient: so much a batch, the batch makes a yield. */
  public record Share(BigDecimal quantity, BigDecimal made, BigDecimal yield) {
    public Share {
      quantity = bounded(quantity);
      made = bounded(made);
      yield = bounded(yield);
    }
  }

  /** What making this much takes of an ingredient of which a batch of the yield takes so much. */
  public static BigDecimal needed(
      BigDecimal quantity, BigDecimal made, BigDecimal yield, boolean fractional) {
    return needed(List.of(new Share(quantity, made, yield)), fractional);
  }

  /**
   * What several variants to make take of one ingredient together: added as one exact fraction and
   * rounded once, half up to three decimals (ADR 0017), or up to the next whole number for a unit
   * that is whole, since half an egg takes an egg.
   */
  public static BigDecimal needed(List<Share> shares, boolean fractional) {
    BigDecimal numerator = BigDecimal.ZERO;
    BigDecimal denominator = BigDecimal.ONE;
    for (var share : shares) {
      BigDecimal taken = share.quantity().multiply(share.made());
      numerator = numerator.multiply(share.yield()).add(taken.multiply(denominator));
      denominator = denominator.multiply(share.yield());
    }
    return fractional
        ? numerator.divide(denominator, 3, RoundingMode.HALF_UP)
        : numerator.divide(denominator, 0, RoundingMode.CEILING);
  }

  /** How much of what is needed the usable stock does not cover: never below 0. */
  public static BigDecimal shortBy(BigDecimal needed, BigDecimal usable) {
    return needed.subtract(usable).max(BigDecimal.ZERO);
  }

  /** An exponent such as 1e400 is never expanded, nor that of a zero, which is a plain 0. */
  private static BigDecimal bounded(BigDecimal value) {
    if (value.signum() == 0) return BigDecimal.ZERO;
    if (value.compareTo(LARGEST) > 0)
      throw new IllegalArgumentException("Use at most " + LARGEST.toPlainString());
    return value;
  }
}
