package ph.com.ridgewell.county.api;

import java.math.BigDecimal;
import ph.com.ridgewell.county.domain.Quantity;
import ph.com.ridgewell.county.domain.Results;

/** The wire form of what there is to make. */
final class ProductionViews {
  private ProductionViews() {}

  static Views.ProductionRun run(Results.ProductionRun run) {
    return new Views.ProductionRun(
        run.date().toString(),
        run.lines().stream().map(ProductionViews::line).toList(),
        run.ingredients().stream().map(ProductionViews::ingredient).toList(),
        run.unconfirmedCount());
  }

  private static Views.ProductionLine line(Results.ProductionLine l) {
    return new Views.ProductionLine(
        l.productId(),
        l.productName(),
        l.variantId(),
        l.variantLabel(),
        l.unit(),
        Quantity.wire(l.quantity()),
        l.orderCount(),
        l.recipe(),
        known(l.onHand()),
        known(l.expired()));
  }

  private static Views.ProductionIngredient ingredient(Results.ProductionIngredient i) {
    return new Views.ProductionIngredient(
        i.variantId(),
        i.productId(),
        i.productName(),
        i.variantLabel(),
        i.unit(),
        Quantity.wire(i.needed()),
        known(i.onHand()),
        known(i.expired()),
        known(i.shortBy()));
  }

  private static BigDecimal known(BigDecimal quantity) {
    return quantity == null ? null : Quantity.wire(quantity);
  }
}
