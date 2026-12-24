package ph.com.ridgewell.county.api;

import ph.com.ridgewell.county.domain.Results;

/** The wire form of the owner's delivery calendar. */
final class DeliveryCalendarViews {
  private DeliveryCalendarViews() {}

  static Views.DeliveryCalendar calendar(Results.DeliveryCalendar calendar) {
    return new Views.DeliveryCalendar(
        calendar.cutoffs().stream()
            .map(c -> new Views.DayCutoff(c.day(), WireTimes.clock(c.cutoff())))
            .toList(),
        calendar.blackouts().stream()
            .map(b -> new Views.Blackout(b.date().toString(), b.label(), b.openOrders()))
            .toList());
  }
}
