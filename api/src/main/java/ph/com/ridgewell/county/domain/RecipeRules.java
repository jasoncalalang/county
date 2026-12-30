package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.util.List;

/** What a recipe asks for: how much of an ingredient goes into what is made (plan PI13). */
public final class RecipeRules {
  private RecipeRules() {}

  /** Most ingredients a recipe has. */
  public static final int MAX_LINES = 30;

  /** What one variant to make takes of an ingredient: so much a batch, the batch makes a yield. */
  public record Share(BigDecimal quantity, BigDecimal made, BigDecimal yield) {}

  public static BigDecimal needed(
      BigDecimal quantity, BigDecimal made, BigDecimal yield, boolean fractional) {
    throw new UnsupportedOperationException();
  }

  public static BigDecimal needed(List<Share> shares, boolean fractional) {
    throw new UnsupportedOperationException();
  }

  public static BigDecimal shortBy(BigDecimal needed, BigDecimal usable) {
    throw new UnsupportedOperationException();
  }
}
