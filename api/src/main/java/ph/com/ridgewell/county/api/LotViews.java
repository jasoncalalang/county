package ph.com.ridgewell.county.api;

import java.util.List;
import ph.com.ridgewell.county.domain.Quantity;
import ph.com.ridgewell.county.domain.Results;

/** The wire form of lots. */
final class LotViews {
  private LotViews() {}

  static Views.Lots lots(List<Results.Lot> lots) {
    return new Views.Lots(lots.stream().map(LotViews::lot).toList());
  }

  static Views.LotChange change(Results.LotChange c) {
    return new Views.LotChange(
        StockViews.row(c.level()), lot(c.lot()), StockViews.movement(c.movement()));
  }

  private static Views.Lot lot(Results.Lot l) {
    return new Views.Lot(
        l.id(),
        l.variantId(),
        l.code(),
        l.expiresOn() == null ? null : l.expiresOn().toString(),
        Quantity.wire(l.onHand()),
        l.expired(),
        l.daysLeft());
  }
}
