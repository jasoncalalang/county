package ph.com.ridgewell.county.domain;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * What dates an order (plan PI7, section 1): the business's cut-off and the cut-off of any weekday
 * that has its own, the days delivered on, and the dates without delivery. Pure, and independent of
 * the system timezone like {@link DeliveryDates}.
 *
 * <p>At {@code now}, in {@code zone}: the cut-off is today's weekday's, else the business's; the
 * earliest date is tomorrow before it and the day after from it on; the delivery date is the first
 * delivery day on or after the earliest that is not a day without delivery.
 */
public record DeliveryCalendar(
    LocalTime cutoff,
    Map<DayOfWeek, LocalTime> cutoffByDay,
    Set<DayOfWeek> deliveryDays,
    Set<LocalDate> blackouts) {

  public DeliveryCalendar {
    if (cutoff == null
        || cutoffByDay == null
        || hasNull(cutoffByDay.keySet())
        || hasNull(cutoffByDay.values())
        || deliveryDays == null
        || deliveryDays.isEmpty()
        || hasNull(deliveryDays)
        || blackouts == null
        || hasNull(blackouts))
      throw new IllegalArgumentException(
          "A cut-off, cut-offs by weekday, at least one delivery day and the days without delivery"
              + " are required");
    cutoffByDay = Map.copyOf(cutoffByDay);
    deliveryDays = Set.copyOf(deliveryDays);
    blackouts = Set.copyOf(blackouts);
  }

  /** The cut-off for an order placed at {@code now}: its weekday's, else the business's. */
  public LocalTime cutoffAt(Instant now, ZoneId zone) {
    requireTime(now, zone);
    return cutoffByDay.getOrDefault(now.atZone(zone).getDayOfWeek(), cutoff);
  }

  /** The delivery date of an order placed at {@code now}. */
  public LocalDate dateFor(Instant now, ZoneId zone) {
    LocalTime cutoff = cutoffAt(now, zone);
    var local = now.atZone(zone);
    LocalDate date = local.toLocalDate().plusDays(local.toLocalTime().isBefore(cutoff) ? 1 : 2);
    // Every day without delivery can hold back the date by at most a week.
    for (int i = 0; i < 7 * (blackouts.size() + 1); i++, date = date.plusDays(1))
      if (deliveryDays.contains(date.getDayOfWeek()) && !blackouts.contains(date)) return date;
    throw new IllegalStateException("No delivery date within the calendar's bound");
  }

  /**
   * A reseller's delivery days: the business's days that are also theirs. One with no days of
   * their own, or none left in common, follows the business's days.
   */
  public static Set<DayOfWeek> effectiveDays(Set<DayOfWeek> business, Set<DayOfWeek> reseller) {
    if (business == null
        || business.isEmpty()
        || hasNull(business)
        || reseller == null
        || hasNull(reseller))
      throw new IllegalArgumentException("The business's delivery days and the reseller's are required");
    Set<DayOfWeek> common = EnumSet.copyOf(business);
    common.retainAll(reseller);
    return common.isEmpty() ? Set.copyOf(business) : common;
  }

  /** Whether a collection holds null; unlike {@code contains(null)}, safe on immutable ones. */
  private static boolean hasNull(Collection<?> values) {
    return values.stream().anyMatch(Objects::isNull);
  }

  private static void requireTime(Instant now, ZoneId zone) {
    if (now == null || zone == null)
      throw new IllegalArgumentException("A time and a timezone are required");
  }
}
