package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;
import java.util.stream.Collectors;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.PaymentRecords;

/**
 * What is paid and what is owed (ADR 0026, 9): the one class that adds up payments. Nothing it says
 * is stored, so it is read again wherever it is shown.
 */
@ApplicationScoped
public class Receivables {
  /** What is paid of an order {@code o}, for a query over orders. */
  private static final String PAID_OF =
      "(select coalesce(sum(l.amount), 0) from PaymentAllocation l"
          + " where l.tenantId = o.tenantId and l.orderId = o.id)";

  /** The money of each of these orders of the business, by id. */
  Map<Long, PaymentRecords.OrderMoney> ofOrders(long tenantId, Collection<Long> orders) {
    return SalesOrder.getEntityManager()
        .createQuery(
            "select o.id, o.total, o.status, "
                + PAID_OF
                + " from SalesOrder o where o.tenantId = :tenant and o.id in :orders",
            Object[].class)
        .setParameter("tenant", tenantId)
        .setParameter("orders", orders)
        .getResultStream()
        .collect(Collectors.toMap(row -> (Long) row[0], Receivables::money));
  }

  private static PaymentRecords.OrderMoney money(Object[] row) {
    return PaymentRecords.OrderMoney.of(
        (BigDecimal) row[1],
        (BigDecimal) row[3],
        OrderRules.Status.CANCELLED.wire().equals(row[2]));
  }
}
