package ph.com.ridgewell.county.api;

import java.util.List;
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
        r.priceTierId());
  }

  static List<Views.Reseller> resellers(List<Results.Reseller> resellers) {
    return resellers.stream().map(ResellerViews::reseller).toList();
  }
}
