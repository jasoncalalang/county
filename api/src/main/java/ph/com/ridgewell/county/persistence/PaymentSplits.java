package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.NONE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.PaymentRecords;
import ph.com.ridgewell.county.domain.Refusal;

/** Whether the orders a payment names can take what it brings them (ADR 0026). */
@ApplicationScoped
class PaymentSplits {
  @Inject Receivables receivables;

  /** The orders of a split, by id: each of the business, and of the reseller who paid. */
  Map<Long, SalesOrder> orders(Reseller reseller, List<PaymentRecords.Line> split) {
    Map<Long, SalesOrder> orders = new HashMap<>();
    for (int i = 0; i < split.size(); i++) {
      long id = split.get(i).orderId();
      var order =
          SalesOrder.inTenant(reseller.tenantId, id, null, NONE).orElseThrow(Refusal::notFound);
      if (order.resellerId != reseller.id)
        throw Refusal.field(
            "allocations[" + i + "].orderId", "This order is of another reseller");
      orders.put(id, order);
    }
    return orders;
  }

  /** Refuses a line for a cancelled order, and one for more than its order owes. */
  void check(Reseller reseller, Map<Long, SalesOrder> orders, List<PaymentRecords.Line> split) {
    var money = receivables.ofOrders(reseller.tenantId, orders.keySet());
    for (var line : split) {
      var order = orders.get(line.orderId());
      if (order.currentStatus() == OrderRules.Status.CANCELLED)
        throw Refusal.conflict("Order " + order.number + " is cancelled");
      var due = money.get(order.id).due();
      if (line.amount().compareTo(due) > 0)
        throw Refusal.conflict(
            "Order " + order.number + " has " + due.toPlainString() + " left to pay");
    }
  }
}
