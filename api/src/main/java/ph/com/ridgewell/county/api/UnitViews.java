package ph.com.ridgewell.county.api;

import ph.com.ridgewell.county.domain.Results;

/** The wire form of a business's units. */
final class UnitViews {
  private UnitViews() {}

  static Views.Unit unit(Results.Unit u) {
    return new Views.Unit(u.id(), u.name(), u.fractional(), u.active());
  }
}
