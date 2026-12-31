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
      "select p, u.displayName, b.ownerUserId, v, w.displayName from Payment p"
          + " join Business b on b.id = p.tenantId"
          + " join AppUser u on u.id = p.actorUserId"
          + " left join PaymentVoid v on v.tenantId = p.tenantId and v.paymentId = p.id"
          + " left join AppUser w on w.id = v.actorUserId"
          + " where p.tenantId = :tenant";

  private static final String LINES =
      "select l, o.number, o.status from PaymentAllocation l"
          + " join SalesOrder o on o.tenantId = l.tenantId and o.id = l.orderId"
          + " where l.tenantId = :tenant and l.paymentId = :payment"
          + " order by l.id";

  /** A payment of the business. */
  PaymentRecords.Payment of(long tenantId, long paymentId) {
    var row =
        Payment.getEntityManager()
            .createQuery(PAYMENTS + " and p.id = :payment", Object[].class)
            .setParameter("tenant", tenantId)
            .setParameter("payment", paymentId)
            .getSingleResult();
    return payment(row, lines(tenantId, paymentId));
  }

  private static List<Object[]> lines(long tenantId, long paymentId) {
    return PaymentAllocation.getEntityManager()
        .createQuery(LINES, Object[].class)
        .setParameter("tenant", tenantId)
        .setParameter("payment", paymentId)
        .getResultList();
  }

  /** A line counts while its payment stands and its order is not cancelled. */
  private static PaymentRecords.Allocation line(Object[] row, boolean stands) {
    var line = (PaymentAllocation) row[0];
    boolean counted = stands && !OrderRules.Status.CANCELLED.wire().equals(row[2]);
    return new PaymentRecords.Allocation(
        line.orderId, (Long) row[1], line.amount, counted, line.at);
  }

  private static PaymentRecords.Payment payment(Object[] row, List<Object[]> itsLines) {
    var payment = (Payment) row[0];
    var voided = (PaymentVoid) row[3];
    boolean stands = voided == null;
    var lines = itsLines.stream().map(line -> line(line, stands)).toList();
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
        stands ? unapplied(payment, lines) : BigDecimal.ZERO.setScale(2),
        lines,
        stands ? null : new PaymentRecords.Void(voided.reason, voided.at, (String) row[4]));
  }

  private static BigDecimal unapplied(
      Payment payment, List<PaymentRecords.Allocation> lines) {
    return lines.stream()
        .filter(PaymentRecords.Allocation::counted)
        .map(PaymentRecords.Allocation::amount)
        .reduce(payment.amount, BigDecimal::subtract);
  }
}
