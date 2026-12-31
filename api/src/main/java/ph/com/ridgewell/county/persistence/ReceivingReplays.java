package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import ph.com.ridgewell.county.domain.LotRules;
import ph.com.ridgewell.county.domain.Purchases;
import ph.com.ridgewell.county.domain.Refusal;

/** What the key of a receipt already received (plan PI14). Whoever asks holds the purchase order. */
@ApplicationScoped
public class ReceivingReplays {
  /**
   * Whether this was received before for this purchase order. A key that received something else is
   * refused, with nothing said of what. What the screen showed as received is not compared: it was
   * true when the receipt was first sent.
   */
  boolean received(PurchaseOrder order, Purchases.Arrival input) {
    var spent =
        PurchaseReceipt.<PurchaseReceipt>find(
                "tenantId = ?1 and idempotencyKey = ?2", order.tenantId, input.idempotencyKey())
            .firstResultOptional();
    if (spent.isPresent() && !same(spent.get(), order, input))
      throw Refusal.conflict("Idempotency key already used");
    return spent.isPresent();
  }

  /** Whether this is what the receipt is of, whatever the order of its lines. */
  private static boolean same(
      PurchaseReceipt receipt, PurchaseOrder order, Purchases.Arrival input) {
    List<PurchaseReceiptLine> stored =
        PurchaseReceiptLine.list(
            "tenantId = ?1 and receiptId = ?2", receipt.tenantId, receipt.id);
    var sent = input.lines();
    return receipt.poId == order.id
        && receipt.reference.equals(input.reference())
        && stored.size() == sent.size()
        && stored.stream().allMatch(line -> sent.stream().anyMatch(each -> same(line, each)));
  }

  /** The same of the same into the same lot, however the quantity was written. */
  private static boolean same(PurchaseReceiptLine line, Purchases.ArrivedLine sent) {
    return line.poLineId == sent.lineId()
        && line.baseQuantity.compareTo(sent.baseQuantity()) == 0
        && new LotRules.Identity(line.lotCode, line.expiresOn).sameAs(sent.lot());
  }
}
