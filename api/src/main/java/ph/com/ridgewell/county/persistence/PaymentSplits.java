package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_READ;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.PaymentRecords;
import ph.com.ridgewell.county.domain.Refusal;

/**
 * Whether an order takes money, and whether those a payment names take what it brings them (ADR
 * 0026).
 */
@ApplicationScoped
class PaymentSplits {
  @Inject Receivables receivables;

  /**
   * The orders of a split, by id: each of the business, and of the reseller who paid. They are held
   * shared, by ascending id, so none is cancelled or marked before the payment is written.
   */
  Map<Long, SalesOrder> held(Reseller reseller, List<PaymentRecords.Line> split) {
    Map<Long, SalesOrder> orders = new HashMap<>();
    for (int i : byOrder(split)) {
      long id = split.get(i).orderId();
      var order =
          SalesOrder.inTenant(reseller.tenantId, id, null, PESSIMISTIC_READ)
              .orElseThrow(Refusal::notFound);
      if (order.resellerId != reseller.id)
        throw Refusal.field(
            "allocations[" + i + "].orderId", "This order is of another reseller");
      orders.put(id, order);
    }
    return orders;
  }

  /** The places of the lines, by the id of the order each is for. */
  private static int[] byOrder(List<PaymentRecords.Line> split) {
    return IntStream.range(0, split.size())
        .boxed()
        .sorted(Comparator.comparingLong(i -> split.get(i).orderId()))
        .mapToInt(Integer::intValue)
        .toArray();
  }

  /** Whether an order takes money, whatever is paid of it. */
  boolean takes(SalesOrder order) {
    return order.currentStatus() != OrderRules.Status.CANCELLED && !order.paid;
  }

  /** Refuses an order that takes no money. */
  void takesMoney(SalesOrder order) {
    if (takes(order)) return;
    boolean cancelled = order.currentStatus() == OrderRules.Status.CANCELLED;
    throw Refusal.conflict(
        "Order " + order.number + (cancelled ? " is cancelled" : " is marked paid"));
  }

  /** Refuses a line for an order cancelled or marked paid, and one for more than is owed. */
  void check(Reseller reseller, Map<Long, SalesOrder> orders, List<PaymentRecords.Line> split) {
    var money = receivables.ofOrders(reseller.tenantId, orders.keySet());
    for (var line : split) {
      var order = orders.get(line.orderId());
      takesMoney(order);
      var due = money.get(order.id).due();
      if (line.amount().compareTo(due) > 0)
        throw Refusal.conflict(
            "Order " + order.number + " has " + due.toPlainString() + " left to pay");
    }
  }
}
