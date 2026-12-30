package ph.com.ridgewell.county.persistence;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Stream;
import ph.com.ridgewell.county.domain.Purchases;
import ph.com.ridgewell.county.domain.Refusal;

/** What the key of a receipt already received (plan PI14). Whoever asks holds the purchase order. */
final class ReceivingReplays {
  private ReceivingReplays() {}

  /**
   * Whether this was received before for this purchase order. A key that received something else is
   * refused, with nothing said of what. What the screen showed as received is not compared: it was
   * true when the receipt was first sent.
   */
  static boolean received(PurchaseOrder order, Purchases.Arrival input) {
    var spent =
        PurchaseReceipt.<PurchaseReceipt>find(
                "tenantId = ?1 and idempotencyKey = ?2", order.tenantId, input.idempotencyKey())
            .firstResultOptional();
    if (spent.isPresent() && !same(spent.get(), order, input))
      throw Refusal.conflict("Idempotency key already used");
    return spent.isPresent();
  }

  private static boolean same(
      PurchaseReceipt receipt, PurchaseOrder order, Purchases.Arrival input) {
    var stored =
        PurchaseReceiptLine.<PurchaseReceiptLine>list(
                "tenantId = ?1 and receiptId = ?2", receipt.tenantId, receipt.id)
            .stream()
            .map(line -> came(line.poLineId, line.baseQuantity));
    var sent = input.lines().stream().map(line -> came(line.lineId(), line.baseQuantity()));
    return receipt.poId == order.id
        && receipt.reference.equals(input.reference())
        && sorted(stored).equals(sorted(sent));
  }

  /** What came of a line, however the quantity was written. */
  private static String came(long line, BigDecimal quantity) {
    return line + " " + quantity.stripTrailingZeros();
  }

  private static List<String> sorted(Stream<String> lines) {
    return lines.sorted().toList();
  }
}
