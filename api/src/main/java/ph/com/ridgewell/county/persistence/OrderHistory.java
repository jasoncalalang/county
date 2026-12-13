package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.List;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.Role;
import ph.com.ridgewell.county.domain.Wire;

/**
 * The history of an order. Events are written only by an order action, after its rule check has
 * passed and in its transaction, and are never locked: they are not a lock target (ADR 0015).
 */
@ApplicationScoped
public class OrderHistory {
  /** An action by the business's side: the owner or a staff member, recorded by user id. */
  public void byMember(
      SalesOrder order, OrderRules.Status from, OrderRules.Status to, long userId, Instant at) {
    var event = event(order, from, to, OrderRules.Actor.OWNER, at);
    event.actorUserId = userId;
    event.persist();
  }

  public void byReseller(
      SalesOrder order,
      OrderRules.Status from,
      OrderRules.Status to,
      long resellerId,
      Instant at) {
    var event = event(order, from, to, OrderRules.Actor.RESELLER, at);
    event.actorResellerId = resellerId;
    event.persist();
  }

  private static OrderEvent event(
      SalesOrder order,
      OrderRules.Status from,
      OrderRules.Status to,
      OrderRules.Actor actor,
      Instant at) {
    var event = new OrderEvent();
    event.tenantId = order.tenantId;
    event.orderId = order.id;
    event.occurredAt = at;
    event.fromStatus = from.wire();
    event.toStatus = to.wire();
    event.paid = order.paid;
    event.actorType = actor.wire();
    return event;
  }

  private static Results.OrderEvent view(Object[] row, Role role) {
    return new Results.OrderEvent(
        (Instant) row[0],
        Wire.parse(OrderRules.Status.class, (String) row[1]),
        Wire.parse(OrderRules.Status.class, (String) row[2]),
        (Boolean) row[3],
        Wire.parse(OrderRules.Actor.class, (String) row[4]),
        (String) row[5],
        role);
  }

  /** Whether the person who acted was the business's owner; null for a reseller's own action. */
  private static Role roleOf(Long actorUserId, long ownerUserId) {
    if (actorUserId == null) return null;
    return actorUserId == ownerUserId ? Role.OWNER : Role.STAFF;
  }

  /**
   * The order's events, oldest first, as the business sees them: with the actor's name and, for the
   * business's own side, whether the owner or a staff member acted.
   */
  public List<Results.OrderEvent> forOwner(SalesOrder order) {
    long ownerUserId = Business.<Business>findById(order.tenantId).ownerUserId;
    return OrderEvent.getEntityManager()
        .createQuery(
            "select e.occurredAt, e.fromStatus, e.toStatus, e.paid, e.actorType,"
                + " coalesce(u.displayName, r.name), e.actorUserId from OrderEvent e"
                + " left join AppUser u on u.id = e.actorUserId"
                + " left join Reseller r on r.tenantId = e.tenantId and r.id = e.actorResellerId"
                + " where e.tenantId = ?1 and e.orderId = ?2 order by e.occurredAt, e.id",
            Object[].class)
        .setParameter(1, order.tenantId)
        .setParameter(2, order.id)
        .getResultList()
        .stream()
        .map(row -> view(row, roleOf((Long) row[6], ownerUserId)))
        .toList();
  }

  /**
   * The order's events, oldest first, as its reseller sees them: the reseller's own name, and the
   * business name for what the owner did. No owner name, email or id.
   */
  public List<Results.OrderEvent> forReseller(SalesOrder order) {
    String business = Business.<Business>findById(order.tenantId).name;
    return OrderEvent.getEntityManager()
        .createQuery(
            "select e.occurredAt, e.fromStatus, e.toStatus, e.paid, e.actorType,"
                + " coalesce(r.name, ?3) from OrderEvent e"
                + " left join Reseller r on r.tenantId = e.tenantId and r.id = e.actorResellerId"
                + " where e.tenantId = ?1 and e.orderId = ?2 order by e.occurredAt, e.id",
            Object[].class)
        .setParameter(1, order.tenantId)
        .setParameter(2, order.id)
        .setParameter(3, business)
        .getResultList()
        .stream()
        .map(row -> view(row, null))
        .toList();
  }
}
