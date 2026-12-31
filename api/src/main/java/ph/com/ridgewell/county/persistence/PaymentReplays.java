package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import ph.com.ridgewell.county.domain.PaymentRecords;
import ph.com.ridgewell.county.domain.Refusal;

/** What the key of a payment already recorded (ADR 0026). Whoever asks holds the reseller. */
@ApplicationScoped
class PaymentReplays {
  /**
   * The payment of the business this request recorded before, or empty for a key not used yet. A
   * key that recorded another is refused, with nothing said of that one.
   */
  Optional<Payment> of(Reseller reseller, PaymentRecords.Draft draft) {
    var spent =
        Payment.<Payment>find(
                "tenantId = ?1 and idempotencyKey = ?2",
                reseller.tenantId,
                draft.idempotencyKey())
            .firstResultOptional();
    if (spent.isPresent() && !recorded(spent.get(), reseller, draft))
      throw Refusal.conflict("Idempotency key already used");
    return spent;
  }

  /** The note is not compared: what it says changes nothing of the money. */
  private static boolean recorded(
      Payment payment, Reseller reseller, PaymentRecords.Draft draft) {
    return payment.resellerId == reseller.id
        && payment.amount.compareTo(draft.amount()) == 0
        && payment.method.equals(draft.method().wire())
        && payment.reference.equals(draft.reference())
        && payment.paidOn.equals(draft.paidOn())
        && brought(payment).equals(asked(draft.split()));
  }

  /**
   * What each order was brought when it was recorded, in whatever order the lines were sent; not
   * what a use of credit put there since, which may be a second line for one order.
   */
  private static Map<Long, BigDecimal> brought(Payment payment) {
    return PaymentAllocation.<PaymentAllocation>list(
            "tenantId = ?1 and paymentId = ?2 and creditKey is null",
            payment.tenantId,
            payment.id)
        .stream()
        .collect(Collectors.toMap(line -> line.orderId, line -> line.amount));
  }

  private static Map<Long, BigDecimal> asked(List<PaymentRecords.Line> split) {
    return split.stream()
        .collect(Collectors.toMap(PaymentRecords.Line::orderId, PaymentRecords.Line::amount));
  }
}
