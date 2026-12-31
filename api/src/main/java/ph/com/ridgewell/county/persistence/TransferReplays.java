package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.StockTransfers;

/** What the key of a transfer already made (ADR 0024). Whoever asks holds the levels. */
@ApplicationScoped
class TransferReplays {
  /**
   * The transfer of the business this request made before, or empty for a key not used yet. A key
   * that made another is refused, with nothing said of that one.
   */
  Optional<StockTransfer> of(long tenantId, StockTransfers.Request input) {
    var spent =
        StockTransfer.<StockTransfer>find(
                "tenantId = ?1 and idempotencyKey = ?2", tenantId, input.idempotencyKey())
            .firstResultOptional();
    if (spent.isPresent() && !made(spent.get(), input))
      throw Refusal.conflict("Idempotency key already used");
    return spent;
  }

  private static boolean made(StockTransfer transfer, StockTransfers.Request input) {
    return transfer.fromBranchId == input.fromBranchId()
        && transfer.toBranchId == input.toBranchId()
        && transfer.note.equals(input.keptNote())
        && sent(transfer).equals(asked(input));
  }

  /** What went, each as {@link #goods} has it: an amount is the same however it was written. */
  private static List<String> sent(StockTransfer transfer) {
    return StockMovement.<StockMovement>list(
            "tenantId = ?1 and transferId in (?2) and change < 0", transfer.tenantId, transfer.id)
        .stream()
        .map(
            m ->
                m.lotId == null
                    ? goods("variant", m.variantId, m.change.negate())
                    : goods("lot", m.lotId, m.change.negate()))
        .sorted()
        .toList();
  }

  private static List<String> asked(StockTransfers.Request input) {
    return Stream.concat(
            input.lines().stream().map(l -> goods("variant", l.variantId(), l.quantity())),
            input.lotLines().stream().map(l -> goods("lot", l.lotId(), l.quantity())))
        .sorted()
        .toList();
  }

  private static String goods(String of, long id, BigDecimal quantity) {
    return of + " " + id + " " + quantity.stripTrailingZeros();
  }
}
