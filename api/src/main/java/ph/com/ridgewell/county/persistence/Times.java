package ph.com.ridgewell.county.persistence;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** The clock's time at the precision PostgreSQL stores. */
final class Times {
  private Times() {}

  /** The clock's now, at the microsecond precision of a PostgreSQL timestamp. */
  static Instant now(Clock clock) {
    return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
  }
}
