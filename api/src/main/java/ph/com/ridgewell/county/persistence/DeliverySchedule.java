package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import ph.com.ridgewell.county.domain.DeliveryCalendar;

/**
 * The one place a business's delivery calendar is read for dating an order (plan PI7): placing,
 * a quote's estimate, accepting a quote and the price list all ask it.
 */
@ApplicationScoped
class DeliverySchedule {
  /**
   * The calendar that dates an order of this business placed at {@code now}: its cut-off, the
   * cut-offs of weekdays that have their own, its delivery days, and its days without delivery
   * after today. It takes no lock: a placement or
   * quote asks after it holds the business row, so it reads every save committed before it.
   */
  DeliveryCalendar of(Business business, Instant now) {
    return new DeliveryCalendar(
        business.cutoff,
        cutoffsOf(business.id),
        weekdays(business.deliveryDays),
        blackoutsAfter(business.id, now.atZone(Orders.ZONE).toLocalDate()));
  }

  private static Map<DayOfWeek, LocalTime> cutoffsOf(long tenant) {
    Map<DayOfWeek, LocalTime> cutoffs = new EnumMap<>(DayOfWeek.class);
    for (CutoffOverride row : CutoffOverride.<CutoffOverride>list("tenantId = ?1", tenant))
      cutoffs.put(DayOfWeek.of(row.dayOfWeek), row.cutoff);
    return cutoffs;
  }

  private static Set<LocalDate> blackoutsAfter(long tenant, LocalDate today) {
    return new HashSet<>(
        DeliveryBlackout.getEntityManager()
            .createQuery(
                "select b.blackoutDate from DeliveryBlackout b"
                    + " where b.tenantId = ?1 and b.blackoutDate > ?2",
                LocalDate.class)
            .setParameter(1, tenant)
            .setParameter(2, today)
            .getResultList());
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
