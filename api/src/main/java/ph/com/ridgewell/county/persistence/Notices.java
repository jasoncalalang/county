package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import ph.com.ridgewell.county.domain.NotificationRules.Kind;

/**
 * Writes what members are told of (ADR 0028): one row for each event of the other side's, in the
 * event's own transaction, from what its caller holds. It reads nothing and locks nothing: the
 * row's keys take a key-share lock on the order and the quote, which no lock of county's conflicts
 * with.
 */
@ApplicationScoped
public class Notices {
  /** A reseller placed an order. */
  public void placed(SalesOrder order) {
    var notification = new Notification();
    notification.tenantId = order.tenantId;
    notification.branchId = order.branchId;
    notification.resellerId = order.resellerId;
    notification.kind = Kind.ORDER_PLACED.wire();
    notification.orderId = order.id;
    notification.at = order.placedAt;
    notification.persist();
  }
}
