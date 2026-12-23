package ph.com.ridgewell.county.domain;

import java.time.LocalDate;

/** Which dates a day without delivery may be saved for (plan PI7). */
public final class BlackoutDates {
  private BlackoutDates() {}

  public enum Verdict {
    ALLOWED,
    PAST,
    TOO_FAR
  }

  public static Verdict check(LocalDate date, LocalDate today) {
    throw new UnsupportedOperationException();
  }
}
