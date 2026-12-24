package ph.com.ridgewell.county.api;

import java.util.List;
import ph.com.ridgewell.county.domain.Quantity;
import ph.com.ridgewell.county.domain.Results;

/** The wire form of a short-delivery report and the owner's list of them. */
final class DiscrepancyViews {
  private DiscrepancyViews() {}

  static Views.Discrepancy discrepancy(Results.Discrepancy r) {
    return new Views.Discrepancy(
        r.id(),
        r.orderId(),
        r.orderNumber(),
        r.filedBy().wire(),
        WireTimes.instant(r.filedAt()),
        r.status().wire(),
        r.note(),
        r.resolutionNote(),
        r.resolvedBy() == null ? null : r.resolvedBy().wire(),
        WireTimes.instant(r.resolvedAt()),
        r.shortfallTotal(),
        r.lines().stream()
            .map(
                l ->
                    new Views.DiscrepancyLine(
                        l.sellingUnitId(),
                        l.productId(),
                        l.productName(),
                        l.variantLabel(),
                        l.unit(),
                        l.fractional(),
                        Quantity.wire(l.orderedQuantity()),
                        Quantity.wire(l.receivedQuantity()),
                        l.price(),
                        l.shortfallTotal()))
            .toList());
  }

  static List<Views.DiscrepancySummary> summaries(List<Results.DiscrepancySummary> reports) {
    return reports.stream()
        .map(
            r ->
                new Views.DiscrepancySummary(
                    r.id(),
                    r.orderId(),
                    r.orderNumber(),
                    r.resellerId(),
                    r.resellerName(),
                    r.filedBy().wire(),
                    r.status().wire(),
                    r.shortfallTotal(),
                    WireTimes.instant(r.filedAt())))
        .toList();
  }
}
