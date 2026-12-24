package ph.com.ridgewell.county.domain;

import java.time.LocalDate;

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
    throw new UnsupportedOperationException();
  }
}
