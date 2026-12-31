package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.NONE;
import static jakarta.persistence.LockModeType.PESSIMISTIC_READ;
import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.OwnerOrder;
import ph.com.ridgewell.county.domain.PaymentRecords;
import ph.com.ridgewell.county.domain.Refusal;

/**
 * Puts a reseller's credit on an order (ADR 0026, 4): what is left of payments already recorded, as
 * new lines of those payments. No payment is written and none is changed. Lock order: the reseller
 * for writing, then the order, shared.
 */
@ApplicationScoped
public class PaymentCredit {
  @Inject Clock clock;
  @Inject Orders orders;
  @Inject PaymentSplits splits;
  @Inject Receivables receivables;
  @Inject Tenants tenants;

  /** The order that took credit now or, for a replay, when its key was first used, as it stands. */
  public record Outcome(boolean replay, OwnerOrder order) {}

  /**
   * Gives an order as much as it owes, or all the credit of its reseller if that is less. The key
   * is read under the reseller and before every refusal that what is stored now can bring.
   */
  @Transactional
  public Outcome use(String subject, long orderId, UUID key) {
    var caller = tenants.caller(subject);
    long tenant = caller.tenantId();
    long reseller = SalesOrder.resellerOf(tenant, orderId).orElseThrow(Refusal::notFound);
    Reseller.inTenant(tenant, reseller, PESSIMISTIC_WRITE).orElseThrow(Refusal::notFound);
    if (used(tenant, orderId, key))
      return new Outcome(true, orders.ownerView(orders.order(tenant, orderId, null, NONE)));
    var order = orders.order(tenant, orderId, null, PESSIMISTIC_READ);
    BigDecimal due = due(order);
    var credit = receivables.unapplied(order.tenantId, order.resellerId);
    if (credit.isEmpty()) throw Refusal.conflict("This reseller has no credit");
    allocate(caller, order, due, credit, key, Times.now(clock));
    return new Outcome(false, orders.ownerView(order));
  }

  /** Whether this key put credit on this order; one that did on another only is refused. */
  private static boolean used(long tenantId, long orderId, UUID key) {
    var lines =
        PaymentAllocation.<PaymentAllocation>list(
            "tenantId = ?1 and creditKey = ?2", tenantId, key);
    if (lines.isEmpty()) return false;
    if (lines.stream().noneMatch(line -> line.orderId == orderId))
      throw Refusal.conflict("Idempotency key already used");
    return true;
  }

  /** What an order still owes, or why it takes nothing. */
  private BigDecimal due(SalesOrder order) {
    splits.takesMoney(order);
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
