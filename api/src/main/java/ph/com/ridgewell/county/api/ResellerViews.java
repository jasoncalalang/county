package ph.com.ridgewell.county.api;

import ph.com.ridgewell.county.domain.Results;

/** The wire form of a reseller and its order link. */
final class ResellerViews {
  private ResellerViews() {}

  static Views.Reseller reseller(Results.Reseller r) {
    return new Views.Reseller(
        r.id(),
        r.name(),
        r.mobile(),
        r.status().wire(),
        r.token(),
        r.orderLink(),
        WireTimes.instant(r.linkExpiresAt()),
        WireTimes.instant(r.lastOrderAt()),
        r.priceTierId(),
        r.deliveryDays(),
        r.branchId(),
        r.sms(),
        r.owed(),
        r.credit());
  }
}
