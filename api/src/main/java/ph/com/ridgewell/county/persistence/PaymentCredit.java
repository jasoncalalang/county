package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.NONE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.OwnerOrder;
import ph.com.ridgewell.county.domain.PaymentRecords;
import ph.com.ridgewell.county.domain.Refusal;

/**
 * Puts a reseller's credit on an order (ADR 0026, 4): what is left of payments already recorded, as
 * new lines of those payments. No payment is written and none is changed.
 */
@ApplicationScoped
public class PaymentCredit {
  @Inject Clock clock;
  @Inject Orders orders;
  @Inject Receivables receivables;
  @Inject Tenants tenants;

  /** Gives an order as much as it owes, or all the credit of its reseller if that is less. */
  @Transactional
  public OwnerOrder use(String subject, long orderId, UUID key) {
    var caller = tenants.caller(subject);
    var order = orders.order(caller.tenantId(), orderId, null, NONE);
    BigDecimal due = due(order);
    var credit = receivables.unapplied(order.tenantId, order.resellerId);
    if (credit.isEmpty()) throw Refusal.conflict("This reseller has no credit");
    allocate(caller, order, due, credit, key, Times.now(clock));
    return orders.ownerView(order);
  }

  /** What an order still owes, or why it takes nothing. */
  private BigDecimal due(SalesOrder order) {
    if (order.currentStatus() == OrderRules.Status.CANCELLED)
      throw Refusal.conflict("Order " + order.number + " is cancelled");
    if (order.paid) throw Refusal.conflict("Order " + order.number + " is marked paid");
    BigDecimal due = receivables.of(order).due();
    if (due.signum() == 0)
      throw Refusal.conflict("Order " + order.number + " has nothing left to pay");
    return due;
  }

  /** One line for each payment it takes from, in turn, until nothing is owed or left. */
  private static void allocate(
      Caller caller,
      SalesOrder order,
      BigDecimal due,
      List<PaymentRecords.Unapplied> credit,
      UUID key,
      Instant at) {
    for (var left : credit) {
      if (due.signum() == 0) return;
      BigDecimal part = due.min(left.amount());
      var allocation = new PaymentAllocation();
      allocation.tenantId = order.tenantId;
      allocation.resellerId = order.resellerId;
      allocation.paymentId = left.paymentId();
      allocation.orderId = order.id;
      allocation.amount = part;
      allocation.actorUserId = caller.userId();
      allocation.at = at;
      allocation.creditKey = key;
      allocation.persist();
      due = due.subtract(part);
    }
  }
}
