package ph.com.ridgewell.county.api;

import ph.com.ridgewell.county.domain.Quantity;
import ph.com.ridgewell.county.domain.Results;

/** The wire form of stock on hand. */
final class StockViews {
  private StockViews() {}

  static Views.ProductStock product(Results.ProductStock p) {
    return new Views.ProductStock(
        p.productId(),
        p.productName(),
        p.tracked(),
        p.lotsTracked(),
        p.unitName(),
        p.fractional(),
        p.variants().stream().map(StockViews::row).toList());
  }

  static Views.StockRow row(Results.StockRow r) {
    return new Views.StockRow(
        r.id(),
        r.branchId(),
        r.productId(),
        r.productName(),
        r.variantLabel(),
        r.unitName(),
        r.active(),
        r.lotsTracked(),
        Quantity.wire(r.onHand()),
        Quantity.wire(r.withoutLot()),
        Quantity.wire(r.expired()),
        Quantity.wire(r.committed()),
        Quantity.wire(r.available()),
        r.reorderPoint() == null ? null : Quantity.wire(r.reorderPoint()),
        r.low(),
        Quantity.wire(r.onOrder()));
  }

  static Views.StockChange change(Results.StockChange c) {
    return new Views.StockChange(row(c.level()), movement(c.movement()));
  }

  static Views.StockMovement movement(Results.StockMovement m) {
    return new Views.StockMovement(
        m.id(),
        m.branchId(),
        WireTimes.instant(m.at()),
        m.reason().wire(),
        Quantity.wire(m.change()),
        Quantity.wire(m.onHandAfter()),
        m.note(),
        m.orderId(),
        m.orderNumber(),
        m.resellerName(),
        m.lotId(),
        m.lotCode(),
        m.lotExpiresOn() == null ? null : m.lotExpiresOn().toString(),
        m.productionRunId(),
        m.purchaseOrderId(),
        m.purchaseOrderNumber(),
        m.supplierName(),
        m.transferId(),
        m.otherBranchId(),
        m.actorName(),
        m.actorRole().wire());
  }

  static Views.OpenOrders openOrders(Results.OpenOrders orders) {
    return new Views.OpenOrders(
        orders.count(),
        orders.items().stream()
            .map(
                o ->
                    new Views.OpenOrder(
                        o.orderId(),
                        o.number(),
                        o.branchId(),
                        o.resellerName(),
                        o.deliveryDate().toString(),
                        o.status().wire(),
                        Quantity.wire(o.baseQuantity())))
            .toList());
  }
}
