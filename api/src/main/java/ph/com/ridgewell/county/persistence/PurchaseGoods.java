package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_READ;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import ph.com.ridgewell.county.domain.PurchaseRules;
import ph.com.ridgewell.county.domain.Purchases;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.SellingUnitRules;
import ph.com.ridgewell.county.domain.VariantRules;

/**
 * What the lines of a purchase order buy, their products held by the transaction that writes the
 * lines: neither the unit nor the name of one changes until they are stored.
 */
record PurchaseGoods(long tenantId, List<Purchases.Line> lines, Map<Long, Product> byVariant) {

  /** The goods of these lines, their products share-locked by ascending id. */
  static PurchaseGoods held(long tenant, List<Purchases.Line> lines) {
    Map<Long, Long> ids = new HashMap<>();
    for (var line : lines)
      ids.put(
          line.variantId(),
          ProductVariant.productOf(tenant, line.variantId()).orElseThrow(Refusal::notFound));
    Map<Long, Product> products = new HashMap<>();
    for (long id : new TreeSet<>(ids.values()))
      products.put(
          id, Product.inTenant(tenant, id, PESSIMISTIC_READ).orElseThrow(Refusal::notFound));
    Map<Long, Product> byVariant = new HashMap<>();
    ids.forEach((variant, product) -> byVariant.put(variant, products.get(product)));
    return new PurchaseGoods(tenant, lines, byVariant);
  }

  /** The lines as they are stored, in the order sent, or the first refused on its field. */
  List<PurchaseOrderLine> captured() {
    Set<Long> seen = new HashSet<>();
    List<PurchaseOrderLine> captured = new ArrayList<>();
    for (int i = 0; i < lines.size(); i++) {
      var line = lines.get(i);
      String at = "lines[" + i + "].";
      if (!seen.add(line.variantId()))
        throw Refusal.field(at + "variantId", "This item is already on another line");
      captured.add(captured(line, at));
    }
    return captured;
  }

  private PurchaseOrderLine captured(Purchases.Line line, String at) {
    var product = byVariant.get(line.variantId());
    var variant = ProductVariant.of(product, line.variantId()).orElseThrow(Refusal::notFound);
    if (!product.active || !variant.active)
      throw Refusal.field(
          at + "variantId",
          VariantRules.named(product.name, variant.label) + " is no longer available");
    var base = Unit.<Unit>findById(product.unitId);
    var unit = unit(line, base, at);
    within(at + "contains", () -> PurchaseRules.contains(line.contains(), unit.id.equals(base.id)));
    var quantity =
        within(at + "quantity", () -> PurchaseRules.quantity(line.quantity(), unit.fractional));
    var cost = within(at + "cost", () -> PurchaseRules.cost(line.cost()));
    return LineCapture.purchased(product, variant, base, unit, line.contains(), quantity, cost);
  }

  /**
   * The unit a line is bought in: an active one, or the product's own even when it is retired,
   * since a product stays on a retired unit and must still be bought.
   */
  private Unit unit(Purchases.Line line, Unit base, String at) {
    if (line.unitId() == base.id) return base;
    var unit =
        Unit.<Unit>find("tenantId = ?1 and id = ?2", tenantId, line.unitId())
            .firstResultOptional()
            .orElseThrow(Refusal::notFound);
    if (!unit.active) throw Refusal.field(at + "unitId", Units.RETIRED);
    if (!SellingUnitRules.fractionsFit(base.fractional, unit.fractional))
      throw Refusal.field(at + "unitId", SellingUnits.NO_FRACTIONS);
    return unit;
  }

  /** What a rule answers, or its refusal beside the field. */
  static <T> T within(String field, Supplier<T> rule) {
    try {
      return rule.get();
    } catch (IllegalArgumentException e) {
      throw Refusal.field(field, e.getMessage());
    }
  }
}
