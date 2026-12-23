package ph.com.ridgewell.county.domain;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Map;
import java.util.Set;

/** Business-calendar delivery dates; deliberately independent of the system timezone. */
public final class DeliveryDates {
  private DeliveryDates() {}

  /**
   * The delivery date with one cut-off and no days without delivery: {@link DeliveryCalendar}'s
   * rule, which refuses a missing input as this always has.
   */
  public static LocalDate compute(Instant now, ZoneId zone, LocalTime cutoff, Set<DayOfWeek> days) {
    return new DeliveryCalendar(cutoff, Map.of(), days, Set.of()).dateFor(now, zone);
  }
}
