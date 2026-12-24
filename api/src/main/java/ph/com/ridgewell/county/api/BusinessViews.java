package ph.com.ridgewell.county.api;

import ph.com.ridgewell.county.domain.Results;

/** The wire form of the owner's identity, business and settings preview. */
final class BusinessViews {
  private BusinessViews() {}

  static Views.Me me(Results.Me me) {
    return new Views.Me(
        me.subject(),
        new Views.User(me.user().id(), me.user().displayName(), me.user().email()),
        me.tenant() == null ? null : business(me.tenant()),
        me.role() == null ? null : me.role().wire());
  }

  static Views.Business business(Results.Business business) {
    return new Views.Business(
        business.id(),
        business.name(),
        WireTimes.clock(business.cutoff()),
        business.deliveryDays(),
        WireTimes.clock(business.orderWindowStart()),
        WireTimes.clock(business.orderWindowEnd()),
        business.restrictedDays());
  }

  static Views.SettingsPreview preview(Results.SettingsPreview preview) {
    return new Views.SettingsPreview(
        preview.deliveryDate().toString(), WireTimes.clock(preview.cutoff()), preview.timeZone());
  }
}
