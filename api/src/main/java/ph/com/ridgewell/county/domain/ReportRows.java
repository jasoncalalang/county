package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * The rows a downloaded file is built from (plan PI8). They are not {@link Results}: a file has no
 * view to mirror, so its exact header and records are pinned by the tests. No row carries a
 * tenant, a reseller's token or an order link.
 */
public final class ReportRows {
  private ReportRows() {}

  /** The most records a file holds after its header; more is refused, never cut short. */
  public static final int MAX_ROWS = 20_000;

  /** The most orders a statement lists; more is refused, never cut short. */
  public static final int MAX_STATEMENT_ORDERS = 1_000;

  /** The most payments a statement lists; more is refused, never cut short. */
  public static final int MAX_STATEMENT_PAYMENTS = 500;

  /** The lines of the orders file, and whether it says where each order is: with two branches. */
  public record OrderFile(boolean ofBranches, List<OrderLine> lines) {}

  /**
   * One line of an order, with the line's captured product, variant, unit and price, what that
   * unit contained of which base unit (ADR 0012), and the branch the order is at.
   */
  public record OrderLine(
      long orderNumber,
      Instant placedAt,
      LocalDate deliveryDate,
      OrderRules.Status status,
      boolean paid,
      String resellerName,
      String resellerMobile,
      String productName,
      String unit,
      BigDecimal quantity,
      BigDecimal unitPrice,
      BigDecimal lineTotal,
      String note,
      int contains,
      BigDecimal baseQuantity,
      String baseUnit,
      String variantLabel,
      String branch) {}

  /** A reseller's delivered orders in the period: how many, what they come to, and paid or not. */
  public record ResellerSales(
      String resellerName,
      String resellerMobile,
      long orders,
      BigDecimal sales,
      BigDecimal paid,
      BigDecimal unpaid) {}

  /** A variant's delivered quantity and sales in the period, under its current names and unit. */
  public record ProductSales(
      String productName,
      String unit,
      BigDecimal quantity,
      BigDecimal sales,
      String variantLabel) {}

  /** A delivery date's delivered orders: how many, what they come to, and paid or not. */
  public record DateSales(
      LocalDate deliveryDate, long orders, BigDecimal sales, BigDecimal paid, BigDecimal unpaid) {}
}
