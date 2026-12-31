package ph.com.ridgewell.county.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import ph.com.ridgewell.county.domain.Purchases;
import ph.com.ridgewell.county.domain.Quantity;

/** The wire form of the suppliers and of what is ordered of them (plan PI14). */
public final class PurchaseViews {
  private PurchaseViews() {}

  @Schema(name = "SupplierView", description = "Who the business buys from; only the owner sees it")
  public record Supplier(
      long id,
      String name,
      @Schema(description = "Who to ask for, empty for none") String contactName,
      @Schema(nullable = true) String mobile,
      @Schema(nullable = true) String email,
      String address,
      String note,
      @Schema(description = "A retired supplier takes no new purchase order") boolean active) {}

  static Supplier supplier(Purchases.Supplier s) {
    return new Supplier(
        s.id(),
        s.name(),
        s.contactName(),
        s.mobile(),
        s.email(),
        s.address(),
        s.note(),
        s.active());
  }

  @Schema(name = "PurchaseOrderView", description = "What is ordered of a supplier; only the owner sees it")
  public record PurchaseOrder(
      long id,
      @Schema(description = "Runs from 1 in each business") long number,
      @Schema(description = "Where it is delivered") long branchId,
      @Schema(enumeration = {"draft", "ordered", "closed", "cancelled"}) String status,
      @Schema(description = "One more at each save of the draft; ordering names it") int revision,
      long supplierId,
      @Schema(description = "As it was when it was ordered; until then as it is now")
          String supplierName,
      @Schema(nullable = true) LocalDate expectedOn,
      String note,
      BigDecimal total,
      Instant createdAt,
      @Schema(nullable = true) Instant orderedAt,
      @Schema(nullable = true, description = "When it was closed or cancelled") Instant closedAt,
      @Schema(nullable = true, description = "Who closed or cancelled it, or received the last of it")
          String closedByName,
      @Schema(nullable = true, enumeration = {"owner", "staff"}) String closedByRole,
      @Schema(
              enumeration = {"none", "partly", "fully"},
              description = "How much of what was ordered came")
          String progress,
      List<PurchaseOrderLine> lines,
      @Schema(description = "Oldest first") List<ReceivingViews.Receipt> receipts) {}

  @Schema(
      name = "PurchaseOrderLineView",
      description = "What is bought of a variant, as it was called when the draft was last saved")
  public record PurchaseOrderLine(
      long id,
      long variantId,
      String productName,
      @Schema(description = "Empty for a product with one variant") String variantLabel,
      long unitId,
      @Schema(description = "The unit it is bought in") String unitName,
      @Schema(description = "Whether that unit takes fractions") boolean fractional,
      @Schema(description = "How much of the base unit one of that unit contains") int contains,
      @Schema(description = "The product's own unit") String baseUnitName,
      BigDecimal quantity,
      @Schema(description = "Of one of the unit it is bought in") BigDecimal cost,
      BigDecimal total,
      @Schema(description = "The quantity in the product's own unit") BigDecimal baseQuantity,
      @Schema(description = "How much of that came") BigDecimal received,
      @Schema(description = "How much of it did not, never below 0") BigDecimal outstanding) {}

  static PurchaseOrder order(Purchases.Order o) {
    var closed = Optional.ofNullable(o.closed());
    return new PurchaseOrder(
        o.id(),
        o.number(),
        o.branchId(),
        o.status().wire(),
        o.revision(),
        o.supplierId(),
        o.supplierName(),
        o.expectedOn(),
        o.note(),
        o.total(),
        o.createdAt(),
        o.orderedAt(),
        closed.map(Purchases.Closed::at).orElse(null),
        closed.map(Purchases.Closed::byName).orElse(null),
        closed.map(by -> by.byRole().wire()).orElse(null),
        o.progress().wire(),
        o.lines().stream().map(PurchaseViews::line).toList(),
        o.receipts().stream().map(ReceivingViews::receipt).toList());
  }

  private static PurchaseOrderLine line(Purchases.OrderLine l) {
    return new PurchaseOrderLine(
        l.id(),
        l.variantId(),
        l.productName(),
        l.variantLabel(),
        l.unitId(),
        l.unitName(),
        l.fractional(),
        l.contains(),
        l.baseUnitName(),
        l.quantity(),
        l.cost(),
        l.total(),
        l.baseQuantity(),
        Quantity.wire(l.received()),
        Quantity.wire(l.outstanding()));
  }

  @Schema(name = "PurchaseOrderRowView")
  public record PurchaseOrderRow(
      long id,
      long number,
      @Schema(description = "Where it is delivered") long branchId,
      @Schema(enumeration = {"draft", "ordered", "closed", "cancelled"}) String status,
      String supplierName,
      @Schema(nullable = true) LocalDate expectedOn,
      BigDecimal total,
      Instant createdAt) {}

  static PurchaseOrderRow row(Purchases.OrderRow o) {
    return new PurchaseOrderRow(
        o.id(),
        o.number(),
        o.branchId(),
        o.status().wire(),
        o.supplierName(),
        o.expectedOn(),
        o.total(),
        o.createdAt());
  }

  @Schema(
      name = "PurchaseLastLineView",
      description = "How a variant was last bought of a supplier, on what was ordered or closed")
  public record LastLine(
      long variantId,
      long unitId,
      @Schema(description = "The unit it was bought in, as it was called then") String unitName,
      @Schema(description = "How much of the product's own unit one of that unit contained")
          int contains,
      BigDecimal cost) {}

  static LastLine lastLine(Purchases.LastLine l) {
    return new LastLine(l.variantId(), l.unitId(), l.unitName(), l.contains(), l.cost());
  }
}
