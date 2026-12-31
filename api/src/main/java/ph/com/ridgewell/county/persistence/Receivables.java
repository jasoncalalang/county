package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.NONE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.TypedQuery;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.PaymentRecords;
import ph.com.ridgewell.county.domain.PaymentRules;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Wire;

/**
 * What is paid and what is owed (ADR 0026, 9): the one class that adds up payments. Nothing it says
 * is stored, so it is read again wherever it is shown.
 */
@ApplicationScoped
public class Receivables {
  /** That a line {@code l} is of a payment that stands. */
  private static final String STANDS =
      "not exists (select v.paymentId from PaymentVoid v"
          + " where v.tenantId = l.tenantId and v.paymentId = l.paymentId)";

  /**
   * What is paid of an order {@code o}, for a query over orders: all of it once it is marked paid,
   * whatever was recorded for it.
   */
  static final String PAID_OF =
      "(case when o.paid = true then o.total else"
          + " (select coalesce(sum(l.amount), 0) from PaymentAllocation l"
          + " where l.tenantId = o.tenantId and l.orderId = o.id and "
          + STANDS
          + ") end)";

  private static final String MONEY = "select o.id, o.total, o.status, " + PAID_OF;

  /** What was delivered is owed; an order still to be delivered is not. */
  private static final String OWED =
      "(select coalesce(sum(o.total - "
          + PAID_OF
          + "), 0) from SalesOrder o"
          + " where o.tenantId = r.tenantId and o.resellerId = r.id and o.status = :status)";

  private static final String CAME =
      "(select coalesce(sum(p.amount), 0) from Payment p"
          + " where p.tenantId = r.tenantId and p.resellerId = r.id"
          + PaymentVoid.NONE_OF
          + ")";

  /** What is for an order that was not cancelled: what a cancelled one was paid is credit. */
  private static final String APPLIED =
      "(select coalesce(sum(l.amount), 0) from PaymentAllocation l"
          + " join SalesOrder o on o.tenantId = l.tenantId and o.id = l.orderId"
          + " where l.tenantId = r.tenantId and l.resellerId = r.id"
          + " and o.status <> :cancelledStatus"
          + " and "
          + STANDS
          + ")";

  /**
   * One statement, so that its sums are of one moment: a payment that commits beside it is in both
   * what came and what is applied, or in neither.
   */
  private static final String ACCOUNTS =
      "select r.id, "
          + OWED
          + ", "
          + CAME
          + ", "
          + APPLIED
          + " from Reseller r where r.tenantId = :tenant and r.id in :resellers";

  private static final String OPEN =
      MONEY
          + ", o.number, o.deliveryDate from SalesOrder o"
          + " where o.tenantId = :tenant and o.resellerId = :resellerId"
          + " and o.status <> :cancelledStatus"
          + " and o.total > "
          + PAID_OF
          + " order by o.deliveryDate, o.number";

  /** What of a payment {@code p} is for an order that was not cancelled. */
  private static final String APPLIED_OF =
      "(select coalesce(sum(l.amount), 0) from PaymentAllocation l"
          + " join SalesOrder o on o.tenantId = l.tenantId and o.id = l.orderId"
          + " where l.tenantId = p.tenantId and l.paymentId = p.id"
          + " and o.status <> :cancelledStatus)";

  private static final String UNAPPLIED =
      "select p.id, p.amount - "
          + APPLIED_OF
          + " from Payment p where p.tenantId = :tenant and p.resellerId = :resellerId"
          + PaymentVoid.NONE_OF
          + " and p.amount > "
          + APPLIED_OF
          + " order by p.paidOn, p.id";

  @Inject Tenants tenants;

  /** What a reseller of the caller's business owes and has left over, and for which orders. */
  @Transactional
  public PaymentRecords.Receivable receivable(String subject, long resellerId) {
    long tenant = tenants.caller(subject).tenantId();
    Reseller.inTenant(tenant, resellerId, NONE).orElseThrow(Refusal::notFound);
    var account = ofResellers(tenant, List.of(resellerId)).get(resellerId);
    var open = open(tenant, resellerId);
    int sent = Math.min(open.size(), PaymentRules.OPEN_ORDERS_MAX);
    return new PaymentRecords.Receivable(
        resellerId,
        account.owed(),
        account.credit(),
        open.subList(0, sent),
        open.size() > sent);
  }

  /** The money of an order. */
  PaymentRecords.OrderMoney of(SalesOrder order) {
    return ofOrders(order.tenantId, List.of(order.id)).get(order.id);
  }

  /** The money of each of these orders of the business, by id. */
  Map<Long, PaymentRecords.OrderMoney> ofOrders(long tenantId, Collection<Long> orders) {
    return query(
            MONEY + " from SalesOrder o where o.tenantId = :tenant and o.id in :orders", tenantId)
        .setParameter("orders", orders)
        .getResultStream()
        .collect(Collectors.toMap(row -> (Long) row[0], Receivables::money));
  }

  /** The account of each of these resellers of the business, by id. */
  Map<Long, PaymentRecords.Account> ofResellers(long tenantId, Collection<Long> resellers) {
    return query(ACCOUNTS, tenantId)
        .setParameter("resellers", resellers)
        .setParameter("status", OrderRules.Status.DELIVERED.wire())
        .setParameter("cancelledStatus", OrderRules.Status.CANCELLED.wire())
        .getResultStream()
        .collect(Collectors.toMap(row -> (Long) row[0], Receivables::account));
  }

  /** The orders that owe, by delivery date then number: one more than is sent, if there is one. */
  private static List<PaymentRecords.OpenOrder> open(long tenantId, long resellerId) {
    return query(OPEN, tenantId)
        .setParameter("resellerId", resellerId)
        .setParameter("cancelledStatus", OrderRules.Status.CANCELLED.wire())
        .setMaxResults(PaymentRules.OPEN_ORDERS_MAX + 1)
        .getResultStream()
        .map(Receivables::openOrder)
        .toList();
  }

  /**
   * The credit of a reseller by the payment it is left of, the earliest day paid first and then as
   * it was recorded. It comes to the credit of their account.
   */
  List<PaymentRecords.Unapplied> unapplied(long tenantId, long resellerId) {
    return query(UNAPPLIED, tenantId)
        .setParameter("resellerId", resellerId)
        .setParameter("cancelledStatus", OrderRules.Status.CANCELLED.wire())
        .getResultStream()
        .map(row -> new PaymentRecords.Unapplied((Long) row[0], pesos(row[1])))
        .toList();
  }

  private static TypedQuery<Object[]> query(String text, long tenantId) {
    return SalesOrder.getEntityManager()
        .createQuery(text, Object[].class)
        .setParameter("tenant", tenantId);
  }

  private static PaymentRecords.Account account(Object[] row) {
    return new PaymentRecords.Account(pesos(row[1]), pesos(row[2]).subtract(pesos(row[3])));
  }

  /** A sum of nothing is a zero without centavos. */
  private static BigDecimal pesos(Object sum) {
    return ((BigDecimal) sum).setScale(2);
  }

  /** Of a row that starts as {@link #MONEY} does. */
  private static PaymentRecords.OrderMoney money(Object[] row) {
    return PaymentRecords.OrderMoney.of(
        (BigDecimal) row[1],
        (BigDecimal) row[3],
        OrderRules.Status.CANCELLED.wire().equals(row[2]));
  }

  private static PaymentRecords.OpenOrder openOrder(Object[] row) {
    var money = money(row);
    return new PaymentRecords.OpenOrder(
        (Long) row[0],
        (Long) row[4],
        (LocalDate) row[5],
        Wire.parse(OrderRules.Status.class, (String) row[2]),
        (BigDecimal) row[1],
        money.paid(),
        money.due());
  }
}
