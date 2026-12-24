package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** Which dates a day without delivery may be saved for: today to two years ahead (plan PI7, D7). */
class BlackoutDatesTest {
  private static final LocalDate TODAY = LocalDate.of(2026, 11, 16);

  @Test
  void todayAndTwoYearsAheadAreAllowedAndNothingOutsideThem() {
    assertEquals(BlackoutDates.Verdict.ALLOWED, BlackoutDates.check(TODAY, TODAY));
    assertEquals(BlackoutDates.Verdict.ALLOWED, BlackoutDates.check(TODAY.plusDays(1), TODAY));
    assertEquals(
        BlackoutDates.Verdict.ALLOWED, BlackoutDates.check(LocalDate.of(2028, 11, 16), TODAY));
    assertEquals(BlackoutDates.Verdict.PAST, BlackoutDates.check(TODAY.minusDays(1), TODAY));
    assertEquals(
        BlackoutDates.Verdict.TOO_FAR, BlackoutDates.check(LocalDate.of(2028, 11, 17), TODAY));
  }
}
