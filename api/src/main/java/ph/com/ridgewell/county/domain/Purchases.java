package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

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

  /**
   * A purchase order as it is stored; the supplier's name is the captured one once ordered, and
   * {@code closed} is null while it is a draft or ordered.
   */
  public record Order(
      long id,
      long number,
      long branchId,
      PurchaseRules.Status status,
      int revision,
      long supplierId,
      String supplierName,
      LocalDate expectedOn,
      String note,
      BigDecimal total,
      Instant createdAt,
      Instant orderedAt,
      Closed closed,
      PurchaseRules.Progress progress,
      List<OrderLine> lines,
      List<Receipt> receipts) {}

  /** When a purchase order was closed or cancelled, and by whom. */
  public record Closed(Instant at, String byName, Role byRole) {}

  /**
   * A line of a purchase order, as the catalog called it when the draft was last saved, with what
   * came and what is still to come in the product's base unit.
   */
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
      BigDecimal baseQuantity,
      BigDecimal received,
      BigDecimal outstanding) {}

  /** A purchase order in the list of them. */
  public record OrderRow(
      long id,
      long number,
      long branchId,
      PurchaseRules.Status status,
      String supplierName,
      LocalDate expectedOn,
      BigDecimal total,
      Instant createdAt) {}

  /** How a variant was last bought of a supplier: by which unit, of how much, at which cost. */
  public record LastLine(
      long variantId, long unitId, String unitName, int contains, BigDecimal cost) {}

  /** An ordered purchase order in the list of what is to come. */
  public record ReceivingRow(
      long id,
      long number,
      long branchId,
      String supplierName,
      LocalDate expectedOn,
      PurchaseRules.Progress progress) {}

  /** What whoever receives sees of a purchase order: no cost, no total and no note. */
  public record Receiving(
      long id,
      long number,
      long branchId,
      PurchaseRules.Status status,
      String supplierName,
      LocalDate expectedOn,
      PurchaseRules.Progress progress,
      List<ReceivingLine> lines,
      List<Receipt> receipts) {}

  /** What is to come of a line and what came, in the product's base unit. */
  public record ReceivingLine(
      long id,
      long variantId,
      long productId,
      String productName,
      String variantLabel,
      String unitName,
      int contains,
      String baseUnitName,
      boolean baseFractional,
      BigDecimal ordered,
      BigDecimal received,
      BigDecimal outstanding,
      boolean tracked,
      boolean lotsTracked) {}

  /** Goods that came for a purchase order, who received them and when. */
  public record Receipt(
      long id,
      Instant at,
      String reference,
      String actorName,
      Role actorRole,
      List<ReceiptLine> lines) {}

  /** What came of a line, in the base unit; the lot as it was typed, empty and null for none. */
  public record ReceiptLine(
      long lineId, BigDecimal baseQuantity, String lotCode, LocalDate expiresOn) {}

  /**
   * What came of a line, what the screen showed as received of it, and what names the lot it is in:
   * no code and no date for none.
   */
  public record ArrivedLine(
      long lineId, BigDecimal baseQuantity, BigDecimal expectedReceived, LotRules.Identity lot) {}

  /** Goods that came at once; the reference without the space around it, empty for none. */
  public record Arrival(String reference, List<ArrivedLine> lines, UUID idempotencyKey) {
    public Arrival {
      reference = reference == null ? "" : reference.trim();
    }
  }

  /** The purchase order goods came with, and what its supplier was called when it was ordered. */
  public record Source(long orderId, long number, String supplierName) {}
}
