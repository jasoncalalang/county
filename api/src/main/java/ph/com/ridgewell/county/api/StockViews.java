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
        p.unitName(),
        p.fractional(),
        p.variants().stream().map(StockViews::row).toList());
  }

  static Views.StockRow row(Results.StockRow r) {
    return new Views.StockRow(
        r.id(),
        r.productId(),
        r.productName(),
        r.variantLabel(),
        r.unitName(),
        r.active(),
        Quantity.wire(r.onHand()),
        Quantity.wire(r.committed()),
        Quantity.wire(r.available()));
  }
}
