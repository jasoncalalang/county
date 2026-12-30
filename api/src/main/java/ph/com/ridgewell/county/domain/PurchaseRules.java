package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * What the business buys from a supplier (plan PI14): what a purchase order may become, and what a
 * line of it may hold. What is refused is an {@link IllegalArgumentException} with the text shown.
 */
public final class PurchaseRules {
  private PurchaseRules() {}

  /** Where a purchase order is. */
  public enum Status implements Wire {
    DRAFT,
    ORDERED,
    CLOSED,
    CANCELLED
  }

  /** A draft is ordered. */
  public static Status ordered(Status current) {
    throw new UnsupportedOperationException();
  }

  /** An ordered one is closed: nothing more is to come. */
  public static Status closed(Status current) {
    throw new UnsupportedOperationException();
  }

  /** A draft or an ordered one is cancelled. */
  public static Status cancelled(Status current) {
    throw new UnsupportedOperationException();
  }

  /** How many of the unit it is bought in, as it was typed. */
  public static BigDecimal quantity(BigDecimal value, boolean fractional) {
    throw new UnsupportedOperationException();
  }

  /** How much of the product's base unit one of the unit it is bought in contains. */
  public static int contains(int value, boolean unitIsBase) {
    throw new UnsupportedOperationException();
  }

  /** What one of the unit it is bought in costs: never rounded, and 0 for goods given free. */
  public static BigDecimal cost(BigDecimal value) {
    throw new UnsupportedOperationException();
  }

  /** What a line comes to, half up to centavos (ADR 0017). */
  public static BigDecimal lineTotal(BigDecimal cost, BigDecimal quantity) {
    throw new UnsupportedOperationException();
  }

  /** What the lines come to together. */
  public static BigDecimal total(List<BigDecimal> lines) {
    throw new UnsupportedOperationException();
  }

  /** The day the goods are expected, or null for none. */
  public static LocalDate expected(LocalDate date, LocalDate today) {
    throw new UnsupportedOperationException();
  }
}
