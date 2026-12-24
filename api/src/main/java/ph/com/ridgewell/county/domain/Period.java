package ph.com.ridgewell.county.domain;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** A period of delivery dates, both ends included. */
public record Period(LocalDate from, LocalDate to) {
  /** The longest period a file or a statement covers, counting both ends. */
  public static final int MAX_DAYS = 366;

  public enum Verdict {
    ALLOWED,
    NOT_ORDERED,
    TOO_LONG
  }

  public Verdict check() {
    if (to.isBefore(from)) return Verdict.NOT_ORDERED;
    if (ChronoUnit.DAYS.between(from, to) + 1 > MAX_DAYS) return Verdict.TOO_LONG;
    return Verdict.ALLOWED;
  }
}
