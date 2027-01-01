package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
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
    write(order, Kind.ORDER_PLACED, order.placedAt);
  }

  /** A reseller cancelled their order. */
  public void cancelled(SalesOrder order) {
    write(order, Kind.ORDER_CANCELLED, order.cancelledAt);
  }

  private static void write(SalesOrder order, Kind kind, Instant at) {
    var notification = new Notification();
    notification.tenantId = order.tenantId;
    notification.branchId = order.branchId;
    notification.resellerId = order.resellerId;
    notification.kind = kind.wire();
    notification.orderId = order.id;
    notification.at = at;
    notification.persist();
  }
}
