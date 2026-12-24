package ph.com.ridgewell.county.domain;

import java.time.LocalDate;
import java.time.Period;

/**
 * Which dates a day without delivery may be saved for (plan PI7): today to two years ahead, both
 * included. The bound keeps a business to at most 732 upcoming days, so the date search ends.
 */
public final class BlackoutDates {
  private BlackoutDates() {}

  /** How far ahead a day without delivery may be. */
  public static final Period LAST = Period.ofYears(2);

  public enum Verdict {
    ALLOWED,
    PAST,
    TOO_FAR
  }

  public static Verdict check(LocalDate date, LocalDate today) {
    if (date.isBefore(today)) return Verdict.PAST;
    if (date.isAfter(today.plus(LAST))) return Verdict.TOO_FAR;
    return Verdict.ALLOWED;
  }
}
