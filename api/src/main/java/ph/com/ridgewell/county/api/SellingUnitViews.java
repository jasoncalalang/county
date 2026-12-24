package ph.com.ridgewell.county.api;

import ph.com.ridgewell.county.domain.Results;

/** The wire form of the units a product is sold by. */
final class SellingUnitViews {
  private SellingUnitViews() {}

  static Views.SellingUnit sellingUnit(Results.SellingUnit s) {
    return new Views.SellingUnit(
        s.id(),
        s.variantId(),
        s.variantLabel(),
        s.unitId(),
        s.unit(),
        s.fractional(),
        s.contains(),
        s.price(),
        s.active());
  }
}
