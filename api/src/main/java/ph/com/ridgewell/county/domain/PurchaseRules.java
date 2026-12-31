package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * What the business buys from a supplier (plan PI14): what a purchase order may become, and what a
 * line of it may hold. What is refused is an {@link IllegalArgumentException} with the text shown.
 */
public final class PurchaseRules {
  private PurchaseRules() {}

  /** Most suppliers a business has, retired ones included. */
  public static final int MAX_SUPPLIERS = 200;

  private static final BigDecimal LEAST = new BigDecimal("0.001");
  private static final BigDecimal MOST = new BigDecimal("9999");
  private static final BigDecimal NOTHING = new BigDecimal("0.00");
  private static final int YEARS_BACK = 1;
  private static final int YEARS_AHEAD = 2;

  /** Where a purchase order is. */
  public enum Status implements Wire {
    DRAFT,
    ORDERED,
    CLOSED,
    CANCELLED
  }

  /** How much of what was ordered came: worked out of the receipts, never stored. */
  public enum Progress implements Wire {
    NONE,
    PARTLY,
    FULLY
  }

  /** What was ordered of a line and what came of it, both in the product's base unit. */
  public record Arrived(BigDecimal ordered, BigDecimal received) {}

  /** A draft is edited, and stays one: what was ordered is never changed. */
  public static Status edited(Status current) {
    return moved(current, Set.of(Status.DRAFT), Status.DRAFT);
  }

  /** A draft is ordered. */
  public static Status ordered(Status current) {
    return moved(current, Set.of(Status.DRAFT), Status.ORDERED);
  }

  /** An ordered one is closed: nothing more is to come. */
  public static Status closed(Status current) {
    return moved(current, Set.of(Status.ORDERED), Status.CLOSED);
  }

  /** A draft or an ordered one is cancelled, unless goods came for it: those stay in the books. */
  public static Status cancelled(Status current, boolean anyReceived) {
    var status = moved(current, Set.of(Status.DRAFT, Status.ORDERED), Status.CANCELLED);
    if (current == Status.ORDERED && anyReceived)
      throw new IllegalArgumentException("Goods were received: close it instead");
    return status;
  }

  /** Goods came for an ordered one, which the last of them closes. */
  public static Status received(Status current, boolean complete) {
    return moved(current, Set.of(Status.ORDERED), complete ? Status.CLOSED : Status.ORDERED);
  }

  /** What is still to come of a line. */
  public static BigDecimal outstanding(BigDecimal ordered, BigDecimal received) {
    return ordered.subtract(received).max(BigDecimal.ZERO);
  }

  /** How much of what these lines ordered came. */
  public static Progress progress(List<Arrived> lines) {
    if (lines.stream().allMatch(line -> line.received().signum() == 0)) return Progress.NONE;
    return lines.stream()
            .allMatch(line -> outstanding(line.ordered(), line.received()).signum() == 0)
        ? Progress.FULLY
        : Progress.PARTLY;
  }

  private static Status moved(Status current, Set<Status> from, Status to) {
    if (!from.contains(current))
      throw new IllegalArgumentException("This purchase order is now " + current.wire());
    return to;
  }

  /**
   * How many of the unit it is bought in, as it was typed. The bounds first: an exponent such as
   * 1e400 is never expanded.
   */
  public static BigDecimal quantity(BigDecimal value, boolean fractional) {
    if (value.compareTo(LEAST) < 0)
      throw new IllegalArgumentException("Use at least " + LEAST.toPlainString());
    if (value.compareTo(MOST) > 0)
      throw new IllegalArgumentException("Use at most " + MOST.toPlainString());
    if (value.stripTrailingZeros().scale() > LEAST.scale())
      throw new IllegalArgumentException("Use up to " + LEAST.scale() + " decimal places");
    if (!UnitRules.allows(fractional, value))
      throw new IllegalArgumentException("Use a whole number");
    return value;
  }

  /** How much of the product's base unit one of the unit it is bought in contains. */
  public static int contains(int value, boolean unitIsBase) {
    if (value < 1 || value > SellingUnitRules.MAX_CONTAINS)
      throw new IllegalArgumentException(
          "Use a whole number from 1 to " + SellingUnitRules.MAX_CONTAINS);
    if (unitIsBase && value != 1)
      throw new IllegalArgumentException("Use 1: this is the product's base unit");
    return value;
  }

  /**
   * What one of the unit it is bought in costs: never rounded, and 0 for goods given free. Its
   * decimals are counted before it is written with two: an exponent such as 1e-50000000 is never
   * expanded.
   */
  public static BigDecimal cost(BigDecimal value) {
    if (value.signum() == 0) return NOTHING;
    if (value.signum() < 0) throw new IllegalArgumentException("Use 0 or more");
    if (value.compareTo(Money.MAXIMUM) > 0)
      throw new IllegalArgumentException("Use at most " + Money.MAXIMUM);
    if (value.stripTrailingZeros().scale() > NOTHING.scale())
      throw new IllegalArgumentException("Use up to " + NOTHING.scale() + " decimal places");
    return Money.price(value);
  }

  /** What a line comes to, half up to centavos (ADR 0017). */
  public static BigDecimal lineTotal(BigDecimal cost, BigDecimal quantity) {
    return cost.multiply(quantity).setScale(2, RoundingMode.HALF_UP);
  }

  /** What the lines come to together. */
  public static BigDecimal total(List<BigDecimal> lines) {
    var total = lines.stream().reduce(NOTHING, BigDecimal::add);
    if (total.compareTo(Money.MAXIMUM) > 0)
      throw new IllegalArgumentException("The total is above " + Money.MAXIMUM);
    return total;
  }

  /**
   * The day the goods are expected, or null for none. A past one is taken: an order agreed by phone
   * last week is written down today.
   */
  public static LocalDate expected(LocalDate date, LocalDate today) {
    if (date != null
        && (date.isBefore(today.minusYears(YEARS_BACK))
            || date.isAfter(today.plusYears(YEARS_AHEAD))))
      throw new IllegalArgumentException("Check the year");
    return date;
  }
}
