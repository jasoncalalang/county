package ph.com.ridgewell.county.api;

import java.util.List;
import ph.com.ridgewell.county.domain.Quantity;
import ph.com.ridgewell.county.domain.Results;

/** The wire form of products, price tiers, tier prices and the production run. */
final class CatalogViews {
  private CatalogViews() {}

  static Views.Product product(Results.Product p) {
    return new Views.Product(
        p.id(),
        p.name(),
        p.unit(),
        p.unitId(),
        p.fractional(),
        p.price(),
        p.active(),
        Quantity.wire(p.minOrderQuantity()),
        p.stockTracked(),
        p.lotsTracked(),
        p.variants().stream().map(CatalogViews::variant).toList(),
        p.sellingUnits().stream().map(SellingUnitViews::sellingUnit).toList());
  }

  static Views.Variant variant(Results.Variant v) {
    return new Views.Variant(v.id(), v.productId(), v.label(), v.active());
  }

  static Views.PriceTier priceTier(Results.PriceTier t) {
    return new Views.PriceTier(t.id(), t.name(), t.active());
  }

  static List<Views.PriceTier> priceTiers(List<Results.PriceTier> tiers) {
    return tiers.stream().map(CatalogViews::priceTier).toList();
  }

  static Views.TierPrices tierPrices(Results.TierPrices t) {
    return new Views.TierPrices(
        t.id(),
        t.name(),
        t.active(),
        t.products().stream().map(CatalogViews::tierPrice).toList());
  }

  private static Views.TierProductPrice tierPrice(Results.TierProductPrice p) {
    return new Views.TierProductPrice(
        p.productId(),
        p.productName(),
        p.variantId(),
        p.variantLabel(),
        p.sellingUnitId(),
        p.unit(),
        p.basePrice(),
        p.tierPrice(),
        p.sellingUnits().stream()
            .map(
                s ->
                    new Views.TierSellingUnitPrice(
                        s.sellingUnitId(), s.unit(), s.contains(), s.basePrice(), s.tierPrice()))
            .toList());
  }

  static Views.ProductionRun productionRun(Results.ProductionRun run) {
    return new Views.ProductionRun(
        run.date().toString(),
        run.lines().stream()
            .map(
                l ->
                    new Views.ProductionLine(
                        l.productId(),
                        l.productName(),
                        l.variantId(),
                        l.variantLabel(),
                        l.unit(),
                        Quantity.wire(l.quantity()),
                        l.orderCount()))
            .toList(),
        run.unconfirmedCount());
  }
}
