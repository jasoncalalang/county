package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;
import static ph.com.ridgewell.county.domain.OrderRules.Actor.OWNER;
import static ph.com.ridgewell.county.domain.OrderRules.Actor.RESELLER;
import static ph.com.ridgewell.county.domain.OrderRules.Status.CANCELLED;
import static ph.com.ridgewell.county.domain.OrderRules.Status.CONFIRMED;
import static ph.com.ridgewell.county.domain.OrderRules.Status.DELIVERED;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.OwnerOrder;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Results;

/**
 * What an owner or a reseller does to an order. One method per action, each one transaction that
 * locks the order, checks the rule, changes the order and records the event. Lock order (ADR 0013,
 * ADR 0023): the reseller for a reseller's cancel, then the order, then for a delivery the stock
 * levels of its variants. The acting member's
 * user id, the owner's or a staff member's, comes from their verified subject and is read without
 * a lock.
 */
@ApplicationScoped
public class OrderActions {
  @Inject Clock clock;
  @Inject Notices notices;
  @Inject OrderHistory history;
  @Inject Orders orders;
  @Inject ResellerLinks links;
  @Inject StockLevels stock;
  @Inject Tenants tenants;
  @Inject SmsQueue texts;

  @Transactional
  public OwnerOrder confirm(String subject, long orderId) {
    var caller = tenants.caller(subject);
    var order = orders.order(caller.tenantId(), orderId, null, PESSIMISTIC_WRITE);
    Instant at = Times.now(clock);
    var from = move(order, CONFIRMED, OWNER);
    order.confirmedAt = at;
    texts.confirmed(order);
    return recordedBy(caller, order, from, CONFIRMED, at);
  }

  @Transactional
  public OwnerOrder cancelByOwner(String subject, long orderId) {
    var caller = tenants.caller(subject);
    var order = orders.order(caller.tenantId(), orderId, null, PESSIMISTIC_WRITE);
    Instant at = Times.now(clock);
    var from = move(order, CANCELLED, OWNER);
    order.cancelledAt = at;
    texts.cancelled(order);
    return recordedBy(caller, order, from, CANCELLED, at);
  }

  @Transactional
  public Results.Order cancelByReseller(String token, long orderId) {
    var reseller = links.resolve(token, PESSIMISTIC_WRITE);
    var order = orders.order(reseller.tenantId, orderId, reseller.id, PESSIMISTIC_WRITE);
    Instant at = Times.now(clock);
    var from = move(order, CANCELLED, RESELLER);
    order.cancelledAt = at;
    history.byReseller(order, from, CANCELLED, reseller.id, at);
    notices.cancelled(order);
    SalesOrder.flush();
    return orders.resellerView(order);
  }

  @Transactional
  public OwnerOrder deliver(String subject, long orderId, boolean paid) {
    var caller = tenants.caller(subject);
    var order = orders.order(caller.tenantId(), orderId, null, PESSIMISTIC_WRITE);
    var levels = stock.held(order);
    Instant at = Times.now(clock);
    var from = move(order, DELIVERED, OWNER);
    stock.delivered(order, levels, caller, at);
    order.deliveredAt = at;
    order.paid = paid;
    order.paidAt = paid ? at : null;
    return recordedBy(caller, order, from, DELIVERED, at);
  }

  @Transactional
  public OwnerOrder markPaid(String subject, long orderId) {
    var caller = tenants.caller(subject);
    var order = orders.order(caller.tenantId(), orderId, null, PESSIMISTIC_WRITE);
    Instant at = Times.now(clock);
    var status = order.currentStatus();
    if (status != DELIVERED || order.paid) throw changed(status);
    order.paid = true;
    order.paidAt = at;
    return recordedBy(caller, order, DELIVERED, DELIVERED, at);
  }

  /** Applies the status rule and returns the status the order had. */
  private static OrderRules.Status move(
      SalesOrder order, OrderRules.Status target, OrderRules.Actor actor) {
    var from = order.currentStatus();
    try {
      OrderRules.transition(from, target, actor);
    } catch (IllegalArgumentException e) {
      throw changed(from);
    }
    order.moveTo(target);
    return from;
  }

  private static Refusal changed(OrderRules.Status status) {
    return Refusal.conflict("Order is now " + status.wire());
  }

  private OwnerOrder recordedBy(
      Caller caller,
      SalesOrder order,
      OrderRules.Status from,
      OrderRules.Status to,
      Instant at) {
    history.byMember(order, from, to, caller.userId(), at);
    SalesOrder.flush();
    return orders.ownerView(order);
  }
}
