package ph.com.ridgewell.county.domain;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Set;

/**
 * When a business takes orders: ordering hours on the days it is not closed. Pure, and
 * independent of the system timezone like {@link DeliveryDates}.
 */
public final class OrderWindow {
  private OrderWindow() {}

  /**
   * Whether ordering is open, when it next opens (null when open) and when it closes today (null
   * when closed, or when no hours are set).
   */
  public record State(boolean open, Instant opensAt, Instant closesAt) {}

  public static State state(
      Instant now,
      ZoneId zone,
      LocalTime start,
      LocalTime end,
      Set<DayOfWeek> restrictedDays) {
    if (now == null
        || zone == null
        || restrictedDays == null
        || restrictedDays.stream().anyMatch(d -> d == null)
        || restrictedDays.size() >= 7
        || (start == null) != (end == null)) {
      throw new IllegalArgumentException(
          "A time, timezone, both or neither of start and end, and at least one open day are"
              + " required");
    }
    var local = now.atZone(zone);
    LocalDate today = local.toLocalDate();
    if (!restrictedDays.contains(today.getDayOfWeek())) {
      if (start == null) return new State(true, null, null);
      LocalTime time = local.toLocalTime();
      if (time.isBefore(start)) return new State(false, instant(today, start, zone), null);
      if (time.isBefore(end)) return new State(true, null, instant(today, end, zone));
    }
    LocalDate next = today.plusDays(1);
    while (restrictedDays.contains(next.getDayOfWeek())) next = next.plusDays(1);
    return new State(false, instant(next, start == null ? LocalTime.MIDNIGHT : start, zone), null);
  }

  private static Instant instant(LocalDate date, LocalTime time, ZoneId zone) {
    return date.atTime(time).atZone(zone).toInstant();
  }
}
