package ph.com.ridgewell.county.api;

import ph.com.ridgewell.county.domain.Quantity;
import ph.com.ridgewell.county.domain.Results;

/** The wire form of a recipe. */
final class RecipeViews {
  private RecipeViews() {}

  static Views.Recipe recipe(Results.Recipe r) {
    return new Views.Recipe(
        r.productId(),
        r.variantId(),
        r.productName(),
        r.variantLabel(),
        r.unitName(),
        r.fractional(),
        r.tracked(),
        r.lotsTracked(),
        r.yield() == null ? null : Quantity.wire(r.yield()),
        r.lines().stream().map(RecipeViews::line).toList());
  }

  private static Views.RecipeLine line(Results.RecipeLine l) {
    return new Views.RecipeLine(
        l.ingredientVariantId(),
        l.productId(),
        l.productName(),
        l.variantLabel(),
        l.unitName(),
        l.fractional(),
        Quantity.wire(l.quantity()),
        l.active(),
        l.tracked(),
        l.onHand() == null ? null : Quantity.wire(l.onHand()),
        l.expired() == null ? null : Quantity.wire(l.expired()));
  }
}
