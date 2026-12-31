package ph.com.ridgewell.county.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import ph.com.ridgewell.county.domain.Purchases;
import ph.com.ridgewell.county.domain.Quantity;

/**
 * The wire form of what is to come of a supplier and of what came (plan PI14). Staff read it: it
 * has no cost, no total, no note and nothing of the supplier but a name.
 */
public final class ReceivingViews {
  private ReceivingViews() {}

  @Schema(name = "ReceivingRowView")
  public record Row(
      long id,
      long number,
      @Schema(description = "Where it is delivered") long branchId,
      String supplierName,
      @Schema(nullable = true) LocalDate expectedOn,
      @Schema(enumeration = {"none", "partly", "fully"}) String progress) {}

  static Row row(Purchases.ReceivingRow r) {
    return new Row(
        r.id(),
        r.number(),
        r.branchId(),
        r.supplierName(),
        r.expectedOn(),
        r.progress().wire());
  }

  @Schema(
      name = "ReceivingView",
      description = "What is to come of a purchase order and what came, in each product's own unit")
  public record Receiving(
      long id,
      long number,
      @Schema(description = "Where it is delivered") long branchId,
      @Schema(enumeration = {"ordered", "closed"}) String status,
      String supplierName,
      @Schema(nullable = true) LocalDate expectedOn,
      @Schema(enumeration = {"none", "partly", "fully"}) String progress,
      List<Line> lines,
      @Schema(description = "Oldest first") List<Receipt> receipts) {}

  @Schema(name = "ReceivingLineView")
  public record Line(
      long id,
      long variantId,
      long productId,
      String productName,
      @Schema(description = "Empty for a product with one variant") String variantLabel,
      @Schema(description = "The unit it is bought in") String unitName,
      @Schema(description = "How much of the product's own unit one of that unit contains")
          int contains,
      @Schema(description = "The product's own unit") String baseUnitName,
      @Schema(description = "Whether the product's own unit takes fractions")
          boolean baseFractional,
      BigDecimal ordered,
      BigDecimal received,
      @Schema(description = "Never below 0, also when more came than was ordered")
          BigDecimal outstanding,
      @Schema(description = "Whether what is received goes into stock") boolean tracked,
      boolean lotsTracked) {}

  @Schema(name = "PurchaseReceiptView", description = "Goods that came for a purchase order")
  public record Receipt(
      long id,
      @Schema(format = "date-time") String at,
      @Schema(description = "The supplier's delivery receipt, empty for none") String reference,
      @Schema(nullable = true) String actorName,
      @Schema(enumeration = {"owner", "staff"}) String actorRole,
      List<ReceiptLine> lines) {}

  @Schema(name = "PurchaseReceiptLineView")
  public record ReceiptLine(
      long lineId,
      BigDecimal baseQuantity,
      @Schema(description = "As it was typed, empty for none") String lotCode,
      @Schema(nullable = true) LocalDate expiresOn) {}

  static Receiving receiving(Purchases.Receiving r) {
    return new Receiving(
        r.id(),
        r.number(),
        r.branchId(),
        r.status().wire(),
        r.supplierName(),
        r.expectedOn(),
        r.progress().wire(),
        r.lines().stream().map(ReceivingViews::line).toList(),
        r.receipts().stream().map(ReceivingViews::receipt).toList());
  }

  private static Line line(Purchases.ReceivingLine l) {
    return new Line(
        l.id(),
        l.variantId(),
        l.productId(),
        l.productName(),
        l.variantLabel(),
        l.unitName(),
        l.contains(),
        l.baseUnitName(),
        l.baseFractional(),
        Quantity.wire(l.ordered()),
        Quantity.wire(l.received()),
        Quantity.wire(l.outstanding()),
        l.tracked(),
        l.lotsTracked());
  }

  static Receipt receipt(Purchases.Receipt r) {
    return new Receipt(
        r.id(),
        WireTimes.instant(r.at()),
        r.reference(),
        r.actorName(),
        r.actorRole().wire(),
        r.lines().stream()
            .map(
                l ->
                    new ReceiptLine(
                        l.lineId(), Quantity.wire(l.baseQuantity()), l.lotCode(), l.expiresOn()))
            .toList());
  }
}
