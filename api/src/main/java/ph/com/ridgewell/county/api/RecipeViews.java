package ph.com.ridgewell.county.api;

import ph.com.ridgewell.county.domain.Quantity;
import ph.com.ridgewell.county.domain.Results;

/** The wire form of a recipe. */
final class RecipeViews {
  private RecipeViews() {}

  static Views.Recipe recipe(Results.StockedRecipe stocked) {
    var r = stocked.recipe();
    return new Views.Recipe(
        r.productId(),
        r.variantId(),
        r.productName(),
        r.variantLabel(),
        r.unitName(),
        r.fractional(),
        stocked.tracked(),
        stocked.lotsTracked(),
        r.yield() == null ? null : Quantity.wire(r.yield()),
        r.lines().stream().map(line -> line(line, stocked.stock().get(line.ingredientVariantId()))).toList());
  }

  /** An ingredient with its stock, null when that is not tracked. */
  private static Views.RecipeLine line(Results.RecipeLine l, Results.OnHand stock) {
    return new Views.RecipeLine(
        l.ingredientVariantId(),
        l.productId(),
        l.productName(),
        l.variantLabel(),
        l.unitName(),
        l.fractional(),
        Quantity.wire(l.quantity()),
        l.active(),
        stock != null,
        stock == null ? null : Quantity.wire(stock.onHand()),
        stock == null ? null : Quantity.wire(stock.expired()));
  }
}
