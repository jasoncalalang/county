package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_READ;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;

/** A variant that was made or went in, of a product the transaction of the run holds. */
record ProductionGoods(Product product, Named named, boolean fractional) {
  /** What a run keeps of what a variant is called. */
  record Named(String product, String label, String unit) {}

  /** What was made and what went in, by variant, their products locked by ascending id. */
  static Map<Long, ProductionGoods> held(long tenant, Requests.ProductionRecord input) {
    Map<Long, Long> ids = new HashMap<>();
    for (long variant : variants(input))
      ids.put(variant, ProductVariant.productOf(tenant, variant).orElseThrow(Refusal::notFound));
    Map<Long, Product> products = new HashMap<>();
    for (long id : new TreeSet<>(ids.values()))
      products.put(
          id, Product.inTenant(tenant, id, PESSIMISTIC_READ).orElseThrow(Refusal::notFound));
    Map<Long, ProductionGoods> goods = new HashMap<>();
    ids.forEach((variant, product) -> goods.put(variant, of(products.get(product), variant)));
    return goods;
  }

  private static Set<Long> variants(Requests.ProductionRecord input) {
    Set<Long> variants = new TreeSet<>();
    variants.add(input.variantId());
    for (var line : input.lines()) variants.add(line.ingredientVariantId());
    return variants;
  }

  private static ProductionGoods of(Product product, long variant) {
    var unit = Unit.<Unit>findById(product.unitId);
    return new ProductionGoods(
        product,
        new Named(
            product.name,
            ProductVariant.of(product, variant).orElseThrow(Refusal::notFound).label,
            unit.name),
        unit.fractional);
  }

  /** The held levels of what is tracked, by variant. */
  static Map<Long, StockLevel> tracked(List<StockLevel> held, Map<Long, ProductionGoods> goods) {
    Map<Long, StockLevel> tracked = new HashMap<>();
    for (var level : held)
      if (goods.get(level.variantId).product().stockTracked) tracked.put(level.variantId, level);
    return tracked;
  }
}
