package ph.com.ridgewell.county.api;

import java.util.List;
import ph.com.ridgewell.county.domain.OwnerOrder;
import ph.com.ridgewell.county.domain.Quantity;
import ph.com.ridgewell.county.domain.Results;

/** The wire form of an order, its history, the order list and the reseller's catalog page. */
final class OrderViews {
  private OrderViews() {}

  /** An order as its business sees it: a link is never told of a branch. */
  static BranchViews.OwnerOrder ownerOrder(OwnerOrder o) {
    return new BranchViews.OwnerOrder(
        order(o.order()),
        o.branchId(),
        o.money().paid(),
        o.money().due(),
        o.money().state().wire(),
        o.payments().newest().stream().map(PaymentViews::payment).toList(),
        o.payments().more(),
        o.onlinePayment() == null ? null : OnlineViews.orderSession(o.onlinePayment()));
  }

  static Views.Order order(Results.Order o) {
    return new Views.Order(
        o.id(),
        o.resellerId(),
        o.resellerName(),
        o.number(),
        WireTimes.instant(o.placedAt()),
        o.deliveryDate().toString(),
        o.status().wire(),
        o.total(),
        o.note(),
        o.paid(),
        WireTimes.instant(o.confirmedAt()),
        WireTimes.instant(o.deliveredAt()),
        WireTimes.instant(o.cancelledAt()),
        WireTimes.instant(o.paidAt()),
        o.lines().stream()
            .map(
                l ->
                    new Views.OrderLine(
                        l.sellingUnitId(),
                        l.productId(),
                        l.productName(),
                        l.variantLabel(),
                        l.unit(),
                        l.fractional(),
                        Quantity.wire(l.quantity()),
                        l.price(),
                        l.total()))
            .toList(),
        o.events().stream()
            .map(
                e ->
                    new Views.OrderEvent(
                        WireTimes.instant(e.at()),
                        e.fromStatus().wire(),
                        e.toStatus().wire(),
                        e.paid(),
                        e.actorType().wire(),
                        e.actorName(),
                        e.actorRole() == null ? null : e.actorRole().wire()))
            .toList());
  }

  static Views.OrderSummary summary(Results.OrderSummary o) {
    return new Views.OrderSummary(
        o.id(),
        o.number(),
        o.branchId(),
        o.resellerId(),
        o.resellerName(),
        WireTimes.instant(o.placedAt()),
        o.deliveryDate().toString(),
        o.status().wire(),
        o.total(),
        o.paid(),
        o.amountPaid(),
        o.amountDue(),
        o.paymentStatus().wire(),
        o.note(),
        o.items().stream()
            .map(i -> new Views.OrderItem(
                        i.productName(), i.variantLabel(), i.unit(), Quantity.wire(i.quantity())))
            .toList());
  }

  static Views.OrderCounts counts(Results.OrderCounts c) {
    return new Views.OrderCounts(
        statusCount(c.placed()),
        statusCount(c.confirmed()),
        statusCount(c.delivered()),
        statusCount(c.cancelled()),
        c.earliestOpenDeliveryDate() == null ? null : c.earliestOpenDeliveryDate().toString());
  }

  private static Views.StatusCount statusCount(Results.StatusCount count) {
    return new Views.StatusCount(count.count(), count.total());
  }

  static Views.Catalog catalog(Results.Catalog c) {
    return new Views.Catalog(
        c.businessName(),
        c.resellerName(),
        c.deliveryDate().toString(),
        WireTimes.clock(c.cutoff()),
        c.orderingOpen(),
        WireTimes.instant(c.opensAt()),
        WireTimes.instant(c.closesAt()),
        c.products().stream()
            .map(
                p ->
                    new Views.CatalogProduct(
                        p.id(),
                        p.name(),
                        p.unit(),
                        p.fractional(),
                        Quantity.wire(p.minOrderQuantity()),
                        Quantity.wire(p.orderedQuantity()),
                        p.sellingUnits().stream()
                            .map(
                                u ->
                                    new Views.CatalogSellingUnit(
                                        u.id(),
                                        u.variantId(),
                                        u.variantLabel(),
                                        u.unit(),
                                        u.fractional(),
                                        u.contains(),
                                        u.price()))
                            .toList()))
            .toList(),
        c.recentOrders().stream()
            .map(
                o ->
                    new Views.RecentOrder(
                        o.id(),
                        o.number(),
                        o.deliveryDate().toString(),
                        o.total(),
                        o.status().wire(),
                        WireTimes.instant(o.placedAt())))
            .toList());
  }
}
