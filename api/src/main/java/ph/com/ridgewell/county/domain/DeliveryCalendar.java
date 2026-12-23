package ph.com.ridgewell.county.domain;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Map;
import java.util.Set;

/** A business's delivery calendar, for one reseller (plan PI7). */
public record DeliveryCalendar(
    LocalTime cutoff,
    Map<DayOfWeek, LocalTime> cutoffByDay,
    Set<DayOfWeek> deliveryDays,
    Set<LocalDate> blackouts) {

  public LocalTime cutoffAt(Instant now, ZoneId zone) {
    throw new UnsupportedOperationException();
  }

  public LocalDate dateFor(Instant now, ZoneId zone) {
    throw new UnsupportedOperationException();
  }

  public static Set<DayOfWeek> effectiveDays(Set<DayOfWeek> business, Set<DayOfWeek> reseller) {
    throw new UnsupportedOperationException();
  }
}
