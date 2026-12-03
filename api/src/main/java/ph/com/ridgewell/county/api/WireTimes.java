package ph.com.ridgewell.county.api;

import java.time.Instant;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

/** How times leave the API, matching what PostgreSQL stores. */
final class WireTimes {
  private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss");

  private WireTimes() {}

  /** HH:mm:ss, or null for a time that was never set. */
  static String clock(LocalTime time) {
    return time == null ? null : time.format(CLOCK);
  }

  /** ISO-8601 in UTC, or null for a time that was never set. */
  static String instant(Instant instant) {
    return instant == null ? null : instant.toString();
  }
}
