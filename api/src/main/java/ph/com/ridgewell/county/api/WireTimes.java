package ph.com.ridgewell.county.api;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

/** How times leave the API, matching what PostgreSQL stores. */
final class WireTimes {
  private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss");

  private WireTimes() {}

  static String clock(LocalTime time) {
    return time.format(CLOCK);
  }
}
