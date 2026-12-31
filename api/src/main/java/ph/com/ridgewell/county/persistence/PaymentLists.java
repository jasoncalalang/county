package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.util.List;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.PaymentRecords;
import ph.com.ridgewell.county.domain.PaymentRules;
import ph.com.ridgewell.county.domain.Wire;

/** What was paid (ADR 0026), with who recorded it and what of it is for which order. */
@ApplicationScoped
public class PaymentLists {
  private static final String PAYMENTS =
      "select p, u.displayName, b.ownerUserId from Payment p"
          + " join Business b on b.id = p.tenantId"
          + " join AppUser u on u.id = p.actorUserId"
          + " where p.tenantId = :tenant";

  private static final String LINES =
      "select l, o.number, o.status from PaymentAllocation l"
          + " join SalesOrder o on o.tenantId = l.tenantId and o.id = l.orderId"
          + " where l.tenantId = :tenant and l.paymentId = :payment"
          + " order by l.id";

  /** A payment this transaction recorded. */
  PaymentRecords.Payment of(Payment payment) {
    var row =
        Payment.getEntityManager()
            .createQuery(PAYMENTS + " and p.id = :payment", Object[].class)
            .setParameter("tenant", payment.tenantId)
            .setParameter("payment", payment.id)
            .getSingleResult();
    return payment(row, lines(payment));
  }

  private static List<PaymentRecords.Allocation> lines(Payment payment) {
    return PaymentAllocation.getEntityManager()
        .createQuery(LINES, Object[].class)
        .setParameter("tenant", payment.tenantId)
        .setParameter("payment", payment.id)
        .getResultStream()
        .map(PaymentLists::line)
        .toList();
  }

  private static PaymentRecords.Allocation line(Object[] row) {
    var line = (PaymentAllocation) row[0];
    boolean counted = !OrderRules.Status.CANCELLED.wire().equals(row[2]);
    return new PaymentRecords.Allocation(
        line.orderId, (Long) row[1], line.amount, counted, line.at);
  }

  private static PaymentRecords.Payment payment(
      Object[] row, List<PaymentRecords.Allocation> lines) {
    var payment = (Payment) row[0];
    return new PaymentRecords.Payment(
        payment.id,
        payment.resellerId,
        payment.amount,
        Wire.parse(PaymentRules.Method.class, payment.method),
        payment.reference,
        payment.note,
        payment.paidOn,
        payment.at,
        (String) row[1],
        OrderHistory.roleOf(payment.actorUserId, (Long) row[2]),
        lines.stream()
            .filter(PaymentRecords.Allocation::counted)
            .map(PaymentRecords.Allocation::amount)
            .reduce(payment.amount, BigDecimal::subtract),
        lines,
        null);
  }
}
