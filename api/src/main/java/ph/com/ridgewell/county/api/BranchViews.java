package ph.com.ridgewell.county.api;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.math.BigDecimal;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import ph.com.ridgewell.county.domain.BranchResult;
import ph.com.ridgewell.county.domain.Quantity;
import ph.com.ridgewell.county.domain.StockTransfers;

/** The wire form of the business's branches (ADR 0024). */
public final class BranchViews {
  private BranchViews() {}

  @Schema(name = "BranchView", description = "A place the business delivers from")
  public record Branch(
      long id,
      String name,
      @Schema(format = "time") String cutoff,
      @Schema(description = "Weekdays, 1 Monday to 7 Sunday") List<Integer> deliveryDays,
      @Schema(description = "A closed branch is kept for what names it, and takes nothing new")
          boolean active,
      @Schema(description = "The one the business has from the start: it is never closed")
          boolean first) {}

  static Branch branch(BranchResult b) {
    return new Branch(
        b.id(), b.name(), WireTimes.clock(b.cutoff()), b.deliveryDays(), b.active(), b.first());
  }

  @Schema(name = "OwnerOrderView", description = "An order, with where it is and what is paid")
  public record OwnerOrder(
      @JsonUnwrapped Views.Order order,
      @Schema(description = "Where it was placed, and is delivered from") long branchId,
      BigDecimal amountPaid,
      BigDecimal amountDue,
      @Schema(enumeration = {"unpaid", "part_paid", "paid"}) String paymentStatus,
      @Schema(description = "The newest 50 payments for it, newest first, voided ones too")
          List<PaymentViews.Payment> payments,
      @Schema(description = "Whether it has older payments: its reseller's list has them all")
          boolean morePayments,
      @Schema(nullable = true, description = "The online payment it awaits, or had in test mode")
          OnlineViews.OrderSession onlinePayment) {}

  @Schema(name = "TracedLotView", description = "A lot, with where else its goods are or were")
  public record TracedLot(
      @JsonUnwrapped Views.LotDetail lot,
      @Schema(description = "The other branches with this code and expiry date, by id")
          List<AlsoAt> alsoAt) {}

  @Schema(name = "AlsoAtView")
  public record AlsoAt(
      long branchId, long lotId, @Schema(description = "0 for none left") BigDecimal onHand) {}

  static TracedLot traced(ph.com.ridgewell.county.domain.TracedLot t) {
    return new TracedLot(
        LotViews.detail(t.lot()),
        t.alsoAt().stream()
            .map(a -> new AlsoAt(a.branchId(), a.lotId(), Quantity.wire(a.onHand())))
            .toList());
  }

  @Schema(
      name = "TransferView",
      description = "Goods that went from one branch to another, under the names of now")
  public record Transfer(
      long id,
      long fromBranchId,
      long toBranchId,
      @Schema(format = "date-time") String at,
      @Schema(description = "Empty for none") String note,
      @Schema(nullable = true, description = "The name now of who moved them") String actorName,
      @Schema(enumeration = {"owner", "staff"}) String actorRole,
      List<TransferLine> lines) {}

  @Schema(name = "TransferLineView")
  public record TransferLine(
      long variantId,
      String productName,
      @Schema(description = "Empty for none") String variantLabel,
      String unitName,
      @Schema(description = "In unitName") BigDecimal quantity,
      @Schema(nullable = true, description = "The lot it was taken from; null for goods in none")
          Long lotId,
      @Schema(description = "Empty for none") String lotCode,
      @Schema(format = "date", nullable = true, description = "The last day it is good, if any")
          String expiresOn) {}

  static Transfer transfer(StockTransfers.Transfer t) {
    return new Transfer(
        t.id(),
        t.fromBranchId(),
        t.toBranchId(),
        WireTimes.instant(t.at()),
        t.note(),
        t.actorName(),
        t.actorRole().wire(),
        t.lines().stream().map(BranchViews::line).toList());
  }

  private static TransferLine line(StockTransfers.MovedLine l) {
    return new TransferLine(
        l.variantId(),
        l.productName(),
        l.variantLabel(),
        l.unitName(),
        Quantity.wire(l.quantity()),
        l.lotId(),
        l.lotCode(),
        l.expiresOn() == null ? null : l.expiresOn().toString());
  }
}
