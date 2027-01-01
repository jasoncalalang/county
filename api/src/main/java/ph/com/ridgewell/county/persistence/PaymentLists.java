package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.NONE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.TypedQuery;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.domain.PaymentRecords;
import ph.com.ridgewell.county.domain.PaymentRules;
import ph.com.ridgewell.county.domain.Period;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.ReportRows;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.Wire;

/** What was paid (ADR 0026), with who recorded it and what of it is for which order. */
@ApplicationScoped
public class PaymentLists {
  private static final String PAYMENTS =
      "select p, u.displayName, b.ownerUserId, v, w.displayName, s from Payment p"
          + " join Business b on b.id = p.tenantId"
          + " join AppUser u on u.id = p.actorUserId"
          + " left join PaymentVoid v on v.tenantId = p.tenantId and v.paymentId = p.id"
          + " left join AppUser w on w.id = v.actorUserId"
          + " left join PaymentSession s on s.tenantId = p.tenantId and s.paymentId = p.id"
          + " where p.tenantId = :tenant";

  private static final String LINES =
      "select l, o.number, o.status, u.displayName from PaymentAllocation l"
          + " join SalesOrder o on o.tenantId = l.tenantId and o.id = l.orderId"
          + " join AppUser u on u.id = l.actorUserId"
          + " where l.tenantId = :tenant and l.paymentId in :payments"
          + " order by l.id";

  private static final String IN_PERIOD =
      "from Payment p where p.tenantId = ?1 and p.resellerId = ?2 and p.paidOn between ?3 and ?4"
          + PaymentVoid.NONE_OF
          + " order by p.paidOn, p.id";

  @Inject Tenants tenants;

  /** A page of what a reseller of the business paid, newest first, voided payments too. */
  @Transactional
  public Results.Page<PaymentRecords.Payment, Paging.PaymentKey> page(
      String subject, long resellerId, Paging.Request<Paging.PaymentKey> request) {
    long tenant = tenants.caller(subject).tenantId();
    Reseller.inTenant(tenant, resellerId, NONE).orElseThrow(Refusal::notFound);
    var after = request.after();
    var query =
        query(
                tenant,
                " and p.resellerId = :resellerId"
                    + (after.isPresent() ? " and p.id < :keyId" : "")
                    + " order by p.id desc")
            .setParameter("resellerId", resellerId)
            .setMaxResults(request.limit() + 1);
    after.ifPresent(key -> query.setParameter("keyId", key.id()));
    return Paging.page(
        query.getResultList(),
        request.limit(),
        page -> payments(tenant, page),
        last -> new Paging.PaymentKey(((Payment) last[0]).id));
  }

  /** A payment of the business. */
  PaymentRecords.Payment of(long tenantId, long paymentId) {
    var read =
        query(tenantId, " and p.id = :payment").setParameter("payment", paymentId).getResultList();
    return payments(tenantId, read).getFirst();
  }

  /**
   * What was paid for an order, newest first, voided payments too: at most {@link
   * PaymentRules#ORDER_PAYMENTS_MAX}, because every action on the order answers with them.
   */
  PaymentRecords.OrderPayments ofOrder(SalesOrder order) {
    var read =
        query(
                order.tenantId,
                " and exists (select l.id from PaymentAllocation l where l.tenantId = p.tenantId"
                    + " and l.paymentId = p.id and l.orderId = :order) order by p.id desc")
            .setParameter("order", order.id)
            .setMaxResults(PaymentRules.ORDER_PAYMENTS_MAX + 1)
            .getResultList();
    int sent = Math.min(read.size(), PaymentRules.ORDER_PAYMENTS_MAX);
    return new PaymentRecords.OrderPayments(
        payments(order.tenantId, read.subList(0, sent)), read.size() > sent);
  }

  /**
   * What a reseller of the business paid on a day of the period, by day then as it was recorded,
   * without voided payments. More than {@link ReportRows#MAX_STATEMENT_PAYMENTS} is refused on
   * {@code to}, never cut short.
   */
  List<PaymentRecords.StatementPayment> inPeriod(long tenantId, long resellerId, Period period) {
    var read =
        Payment.<Payment>find(IN_PERIOD, tenantId, resellerId, period.from(), period.to())
            .range(0, ReportRows.MAX_STATEMENT_PAYMENTS)
            .list();
    if (read.size() > ReportRows.MAX_STATEMENT_PAYMENTS)
      throw Refusal.field("to", "Too many payments for one statement: use a shorter period");
    return read.stream()
        .map(
            p ->
                new PaymentRecords.StatementPayment(
                    p.paidOn,
                    Wire.parse(PaymentRules.Method.class, p.method),
                    p.reference,
                    p.amount))
        .toList();
  }

  /** The payments of the business that meet a condition of the code's own. */
  private static TypedQuery<Object[]> query(long tenantId, String condition) {
    return Payment.getEntityManager()
        .createQuery(PAYMENTS + condition, Object[].class)
        .setParameter("tenant", tenantId);
  }

  private static List<PaymentRecords.Payment> payments(long tenantId, List<Object[]> read) {
    var lines = lines(tenantId, read.stream().map(row -> ((Payment) row[0]).id).toList());
    return read.stream()
        .map(row -> payment(row, lines.getOrDefault(((Payment) row[0]).id, List.of())))
        .toList();
  }

  /** The lines of these payments in the order they were written, by payment: one may have none. */
  private static Map<Long, List<Object[]>> lines(long tenantId, List<Long> payments) {
    return PaymentAllocation.getEntityManager()
        .createQuery(LINES, Object[].class)
        .setParameter("tenant", tenantId)
        .setParameter("payments", payments)
        .getResultStream()
        .collect(Collectors.groupingBy(row -> ((PaymentAllocation) row[0]).paymentId));
  }

  /**
   * A line counts while its payment stands and its order is not cancelled. One written with its
   * payment is of whoever recorded that; a use of credit can be of somebody else, and names them.
   */
  private static PaymentRecords.Allocation line(Object[] row, boolean stands, long ownerUserId) {
    var line = (PaymentAllocation) row[0];
    boolean counted = stands && !OrderRules.Status.CANCELLED.wire().equals(row[2]);
    boolean credit = line.creditKey != null;
    return new PaymentRecords.Allocation(
        line.orderId,
        (Long) row[1],
        line.amount,
        counted,
        line.at,
        credit ? (String) row[3] : null,
        credit ? OrderHistory.roleOf(line.actorUserId, ownerUserId) : null);
  }

  private static PaymentRecords.Payment payment(Object[] row, List<Object[]> itsLines) {
    var payment = (Payment) row[0];
    var voided = (PaymentVoid) row[3];
    var session = (PaymentSession) row[5];
    long owner = (Long) row[2];
    boolean stands = voided == null;
    var lines = itsLines.stream().map(line -> line(line, stands, owner)).toList();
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
        OrderHistory.roleOf(payment.actorUserId, owner),
        stands ? unapplied(payment, lines) : BigDecimal.ZERO.setScale(2),
        lines,
        stands ? null : new PaymentRecords.Void(voided.reason, voided.at, (String) row[4]),
        session != null,
        session == null ? null : session.channel);
  }

  private static BigDecimal unapplied(
      Payment payment, List<PaymentRecords.Allocation> lines) {
    return lines.stream()
        .filter(PaymentRecords.Allocation::counted)
        .map(PaymentRecords.Allocation::amount)
        .reduce(payment.amount, BigDecimal::subtract);
  }
}
