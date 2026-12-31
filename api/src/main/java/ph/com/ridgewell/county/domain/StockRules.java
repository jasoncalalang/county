package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Optional;

/**
 * Stock on hand (ADR 0023), in a product's base unit: why it moves, what is available and low, and
 * what a person may type. What is refused is an {@link IllegalArgumentException} with the text
 * shown beside the field.
 */
public final class StockRules {
  private StockRules() {}

  /** The most a person may type: a count, an adjustment or a reorder point. */
  public static final BigDecimal MAX = new BigDecimal("9999999.999");

  /** The message of an opening count that is not of each of a product's variants once. */
  public static final String EVERY_VARIANT = "Count every variant of this product";

  /** The message of a reason that is not one a person gives. */
  public static final String BY_HAND =
      "Use received, returned, damaged, spoiled, lost or own_use";

  /** The most a note of a movement may hold, in characters. */
  public static final int MAX_NOTE = 200;

  private static final BigDecimal LEAST = new BigDecimal("0.001");
  private static final int DECIMALS = 3;

  /** Which way a reason moves stock, or that only the system gives it and it may move either way. */
  private enum Direction {
    ADDS,
    REMOVES,
    SYSTEM
  }

  /** Why stock moved. */
  public enum Reason implements Wire {
    OPENING(Direction.SYSTEM),
    COUNT(Direction.SYSTEM),
    RECEIVED(Direction.ADDS),
    RETURNED(Direction.ADDS),
    DAMAGED(Direction.REMOVES),
    SPOILED(Direction.REMOVES),
    LOST(Direction.REMOVES),
    OWN_USE(Direction.REMOVES),
    DELIVERED(Direction.SYSTEM),
    /** Put into a lot, or taken out of one: what is on hand stays. */
    LOTTED(Direction.SYSTEM),
    /** Made by a production run, which names it. */
    PRODUCED(Direction.ADDS, false),
    /** Gone into what a production run made. */
    USED(Direction.REMOVES, false),
    /** Gone to another branch by a transfer, which names it. */
    TRANSFER_OUT(Direction.REMOVES, false),
    /** Come from another branch by one. */
    TRANSFER_IN(Direction.ADDS, false);

    private final Direction direction;
    private final boolean byHand;

    Reason(Direction direction) {
      this(direction, direction != Direction.SYSTEM);
    }

    Reason(Direction direction, boolean byHand) {
      this.direction = direction;
      this.byHand = byHand;
    }

    /** The reason this text names, when it is one a person gives. */
    public static Optional<Reason> byHand(String text) {
      return Wire.exact(Reason.class, text).filter(Reason::byHand);
    }

    /** Whether a person gives this reason, rather than the system. */
    public boolean byHand() {
      return byHand;
    }

    /** Whether this reason adds stock, rather than removing it. */
    public boolean adds() {
      return direction == Direction.ADDS;
    }

    /** What an adjustment by this quantity adds to what is on hand: below 0 for stock removed. */
    public BigDecimal change(BigDecimal quantity) {
      return adds() ? quantity : quantity.negate();
    }
  }

  /**
   * What is for sale: what is expired is on hand and is not. Less than nothing when more is promised
   * than that.
   */
  public static BigDecimal available(
      BigDecimal onHand, BigDecimal expired, BigDecimal committed) {
    return onHand.subtract(expired).subtract(committed);
  }

  /** Whether to order again: at the reorder point or under it, for a tracked variant on sale. */
  public static boolean low(
      boolean tracked,
      boolean productActive,
      boolean variantActive,
      BigDecimal reorderPoint,
      BigDecimal available) {
    return tracked
        && productActive
        && variantActive
        && reorderPoint != null
        && available.compareTo(reorderPoint) <= 0;
  }

  /** A quantity to adjust by, as it was typed. */
  public static BigDecimal quantity(BigDecimal value, boolean fractional) {
    if (value.compareTo(LEAST) < 0)
      throw new IllegalArgumentException("Use at least " + LEAST.toPlainString());
    return bounded(value, fractional);
  }

  /** A counted total or a reorder point: as it was typed, or a plain 0. */
  public static BigDecimal total(BigDecimal value, boolean fractional) {
    if (value.signum() < 0) throw new IllegalArgumentException("Use 0 or more");
    return bounded(value, fractional);
  }

  /**
   * The upper bound first: an exponent such as 1e400 is never expanded. Nor is that of a zero such
   * as 0e-100000, which is within every bound: it is answered as 0.
   */
  private static BigDecimal bounded(BigDecimal value, boolean fractional) {
    if (value.signum() == 0) return BigDecimal.ZERO;
    if (value.compareTo(MAX) > 0)
      throw new IllegalArgumentException("Use at most " + MAX.toPlainString());
    if (value.stripTrailingZeros().scale() > DECIMALS)
      throw new IllegalArgumentException("Use up to " + DECIMALS + " decimal places");
    if (!UnitRules.allows(fractional, value))
      throw new IllegalArgumentException("Use a whole number");
    return value;
  }

  /**
   * On hand after an adjustment. More than there is cannot be removed: what is on hand is then
   * wrong, and a count puts it right. An addition may leave less than nothing, as a delivery may.
   */
  public static BigDecimal adjusted(BigDecimal onHand, Reason reason, BigDecimal quantity) {
    BigDecimal after = onHand.add(reason.change(quantity));
    if (reason.adds() && after.compareTo(MAX) > 0)
      throw new IllegalArgumentException("On hand would be above " + MAX.toPlainString());
    if (!reason.adds() && after.signum() < 0)
      throw new IllegalArgumentException(only(onHand) + " on hand: count the stock instead");
    return after;
  }

  /** How a refusal to remove more than there is begins: with how much there is. */
  static String only(BigDecimal there) {
    return there.signum() > 0 ? "Only " + Quantity.wire(there).toPlainString() : "Nothing";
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

  /**
   * Why the lines that name one variant cannot be had, or nothing when they can. One line is told
   * what is left by its own unit where at least one of that unit is; otherwise only the base unit
   * says something true of what is left.
   */
  public static Optional<Shortage> shortage(
      BigDecimal available, List<Wanted> lines, String baseUnit) {
    BigDecimal needed =
        lines.stream().map(Wanted::baseQuantity).reduce(BigDecimal.ZERO, BigDecimal::add);
    if (needed.compareTo(available) <= 0) return Optional.empty();
    if (available.signum() <= 0)
      return Optional.of(new Shortage(Short.OUT_OF_STOCK, needed, BigDecimal.ZERO, baseUnit));
    if (lines.size() > 1)
      return Optional.of(new Shortage(Short.TOGETHER, needed, available, baseUnit));
    var line = lines.getFirst();
    BigDecimal left = inUnit(available, line);
    if (left.signum() > 0)
      return Optional.of(new Shortage(Short.SOME_LEFT, inUnit(needed, line), left, line.unit()));
    return Optional.of(new Shortage(Short.UNIT_TOO_BIG, needed, available, baseUnit));
  }

  /** A quantity of the base unit by a line's unit, rounded down to what that unit takes. */
  private static BigDecimal inUnit(BigDecimal baseQuantity, Wanted line) {
    return baseQuantity.divide(
        BigDecimal.valueOf(line.contains()), line.fractional() ? DECIMALS : 0, RoundingMode.DOWN);
  }
}
