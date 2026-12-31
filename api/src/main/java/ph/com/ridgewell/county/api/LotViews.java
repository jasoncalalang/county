package ph.com.ridgewell.county.api;

import java.time.LocalDate;
import java.util.List;
import ph.com.ridgewell.county.domain.Quantity;
import ph.com.ridgewell.county.domain.Results;

/** The wire form of lots. */
final class LotViews {
  private LotViews() {}

  static Views.Lots lots(List<Results.Lot> lots) {
    return new Views.Lots(lots.stream().map(LotViews::lot).toList());
  }

  static Views.ExpiringLots expiring(Results.ExpiringLots e) {
    return new Views.ExpiringLots(
        e.days(),
        e.count(),
        e.items().stream().map(LotViews::detail).toList(),
        e.withoutLotCount(),
        e.withoutLot().stream().map(StockViews::row).toList());
  }

  static Views.LotDetail detail(Results.LotDetail d) {
    return new Views.LotDetail(
        d.id(),
        d.variantId(),
        d.branchId(),
        d.code(),
        date(d.expiresOn()),
        Quantity.wire(d.onHand()),
        d.expired(),
        d.daysLeft(),
        d.productId(),
        d.productName(),
        d.variantLabel(),
        d.unitName(),
        WireTimes.instant(d.createdAt()));
  }

  static Views.OrderLots ofOrder(List<Results.OrderLot> lots) {
    return new Views.OrderLots(
        lots.stream()
            .map(
                l ->
                    new Views.OrderLot(
                        l.variantId(),
                        l.productName(),
                        l.variantLabel(),
                        l.unitName(),
                        l.lotId(),
                        l.code(),
                        date(l.expiresOn()),
                        Quantity.wire(l.quantity())))
            .toList());
  }

  static Views.LotChange change(Results.LotChange c) {
    return new Views.LotChange(
        StockViews.row(c.level()), lot(c.lot()), StockViews.movement(c.movement()));
  }

  static Views.Lot lot(Results.Lot l) {
    return new Views.Lot(
        l.id(),
        l.variantId(),
        l.branchId(),
        l.code(),
        date(l.expiresOn()),
        Quantity.wire(l.onHand()),
        l.expired(),
        l.daysLeft());
  }

  private static String date(LocalDate date) {
    return date == null ? null : date.toString();
  }
}
