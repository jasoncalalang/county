package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * What the services of purchasing take and answer (plan PI14): who the business buys from and what
 * it orders of them. They stand apart from {@link Requests} and {@link Results}, which are as big as
 * one file should be.
 */
public final class Purchases {
  private Purchases() {}

  /** Who the business buys from; the mobile and the email are null for none. */
  public record Supplier(
      long id,
      String name,
      String contactName,
      String mobile,
      String email,
      String address,
      String note,
      boolean active) {}

  /** What a supplier is saved with, as it was typed; null for what was left out. */
  public record SupplierDetails(
      String name,
      String contactName,
      String mobile,
      String email,
      String address,
      String note) {}

  /** What is bought of one variant, by which unit and for how much, as it was typed. */
  public record Line(
      long variantId, long unitId, int contains, BigDecimal quantity, BigDecimal cost) {}

  /** What a draft says; the date is null for none, and the note for what was left out. */
  public record Draft(long supplierId, LocalDate expectedOn, String note, List<Line> lines) {}

  /** A purchase order as it is stored; the supplier's name is the captured one once ordered. */
  public record Order(
      long id,
      long number,
      PurchaseRules.Status status,
      int revision,
      long supplierId,
      String supplierName,
      LocalDate expectedOn,
      String note,
      BigDecimal total,
      Instant createdAt,
      Instant orderedAt,
      Instant closedAt,
      List<OrderLine> lines) {}

  /** A line of a purchase order, as the catalog called it when the draft was last saved. */
  public record OrderLine(
      long id,
      long variantId,
      String productName,
      String variantLabel,
      long unitId,
      String unitName,
      boolean fractional,
      int contains,
      String baseUnitName,
      BigDecimal quantity,
      BigDecimal cost,
      BigDecimal total,
      BigDecimal baseQuantity) {}

  /** A purchase order in the list of them. */
  public record OrderRow(
      long id,
      long number,
      PurchaseRules.Status status,
      String supplierName,
      LocalDate expectedOn,
      BigDecimal total,
      Instant createdAt) {}

  /** How a variant was last bought of a supplier: by which unit, of how much, at which cost. */
  public record LastLine(
      long variantId, long unitId, String unitName, int contains, BigDecimal cost) {}
}
