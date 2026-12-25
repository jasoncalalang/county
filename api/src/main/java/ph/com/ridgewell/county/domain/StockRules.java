package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/**
 * Stock on hand (ADR 0023), in a product's base unit: why it moves, what is available and low, and
 * what a person may type.
 */
public final class StockRules {
  private StockRules() {}

  /** The most a person may type: a count, an adjustment or a reorder point. */
  public static final BigDecimal MAX = new BigDecimal("9999999.999");

  /** Why stock moved. */
  public enum Reason implements Wire {
    OPENING,
    COUNT,
    RECEIVED,
    RETURNED,
    DAMAGED,
    SPOILED,
    LOST,
    OWN_USE,
    DELIVERED;

    /** The reason this text names, when it is one a person gives. */
    public static Optional<Reason> byHand(String text) {
      throw new UnsupportedOperationException();
    }

    /** Whether a person gives this reason, rather than the system. */
    public boolean byHand() {
      throw new UnsupportedOperationException();
    }

    /** Whether an adjustment for this reason adds stock, rather than removing it. */
    public boolean adds() {
      throw new UnsupportedOperationException();
    }
  }

  public static BigDecimal available(BigDecimal onHand, BigDecimal committed) {
    throw new UnsupportedOperationException();
  }

  public static boolean low(
      boolean tracked,
      boolean productActive,
      boolean variantActive,
      BigDecimal reorderPoint,
      BigDecimal available) {
    throw new UnsupportedOperationException();
  }

  /** A quantity to adjust by, as it was typed. */
  public static BigDecimal quantity(BigDecimal value, boolean fractional) {
    throw new UnsupportedOperationException();
  }

  /** A counted total or a reorder point, which may be 0, as it was typed. */
  public static BigDecimal total(BigDecimal value, boolean fractional) {
    throw new UnsupportedOperationException();
  }

  /** On hand after an adjustment. */
  public static BigDecimal adjusted(BigDecimal onHand, Reason reason, BigDecimal quantity) {
    throw new UnsupportedOperationException();
  }

  /** On hand after a delivery. */
  public static BigDecimal delivered(BigDecimal onHand, BigDecimal baseQuantity) {
    throw new UnsupportedOperationException();
  }

  /** What one line wants of a variant, by its own unit and in the base unit. */
  public record Wanted(String unit, int contains, boolean fractional, BigDecimal baseQuantity) {}

  /** What a refusal of lines above available says. */
  public enum Short {
    OUT_OF_STOCK,
    TOGETHER,
    SOME_LEFT,
    UNIT_TOO_BIG
  }

  /** Which refusal, what the lines need, and what is left; both figures by {@code unit}. */
  public record Shortage(Short kind, BigDecimal needed, BigDecimal left, String unit) {}

  /** Why the lines that name one variant cannot be had, or nothing when they can. */
  public static Optional<Shortage> shortage(
      BigDecimal available, List<Wanted> lines, String baseUnit) {
    throw new UnsupportedOperationException();
  }
}
