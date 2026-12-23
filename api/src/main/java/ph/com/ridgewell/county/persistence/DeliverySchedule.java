package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import ph.com.ridgewell.county.domain.DeliveryCalendar;

/**
 * The one place a business's delivery calendar is read for dating an order (plan PI7): placing,
 * a quote's estimate, accepting a quote and the price list all ask it.
 */
@ApplicationScoped
class DeliverySchedule {
  /** The calendar that dates an order of this business. */
  DeliveryCalendar of(Business business) {
    return plain(business.cutoff, business.deliveryDays);
  }

  /** A calendar of one cut-off and the delivery days, with no weekday cut-offs and no closed days. */
  static DeliveryCalendar plain(LocalTime cutoff, Integer[] deliveryDays) {
    return new DeliveryCalendar(cutoff, Map.of(), weekdays(deliveryDays), Set.of());
  }

  /** Weekdays stored as 1 Monday to 7 Sunday. */
  static Set<DayOfWeek> weekdays(Integer[] days) {
    Set<DayOfWeek> weekdays = EnumSet.noneOf(DayOfWeek.class);
    for (Integer d : days) weekdays.add(DayOfWeek.of(d));
    return weekdays;
  }
}
