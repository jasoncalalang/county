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

  /** A reseller accepted a quote, which placed this order: told as one thing. */
  public void accepted(Quote quote, SalesOrder order) {
    var notification = of(order, Kind.QUOTE_ACCEPTED, quote.acceptedAt);
    notification.quoteId = quote.id;
    notification.persist();
  }

  /** A reseller declined a quote. It is of no order, so the branch is the one they order from. */
  public void declined(Quote quote, Reseller reseller) {
    var notification =
        of(
            quote.tenantId,
            reseller.branchId,
            quote.resellerId,
            Kind.QUOTE_DECLINED,
            quote.declinedAt);
    notification.quoteId = quote.id;
    notification.persist();
  }

  /** A reseller reported what came short of a delivery. */
  public void reported(SalesOrder order, Instant at) {
    write(order, Kind.DISCREPANCY_REPORTED, at);
  }

  /** Money came in online for an order. */
  public void paidOnline(SalesOrder order, Instant at) {
    write(order, Kind.PAID_ONLINE, at);
  }

  private static void write(SalesOrder order, Kind kind, Instant at) {
    of(order, kind, at).persist();
  }

  private static Notification of(SalesOrder order, Kind kind, Instant at) {
    var notification = of(order.tenantId, order.branchId, order.resellerId, kind, at);
    notification.orderId = order.id;
    return notification;
  }

  private static Notification of(
      long tenantId, long branchId, long resellerId, Kind kind, Instant at) {
    var notification = new Notification();
    notification.tenantId = tenantId;
    notification.branchId = branchId;
    notification.resellerId = resellerId;
    notification.kind = kind.wire();
    notification.at = at;
    return notification;
  }
}
