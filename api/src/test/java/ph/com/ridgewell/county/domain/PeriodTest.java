package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** Plan PI8, D6: the period of a file or a statement. */
class PeriodTest {
  private static final LocalDate FROM = LocalDate.of(2026, 12, 1);

  @Test
  void oneDayIsAPeriod() {
    assertEquals(Period.Verdict.ALLOWED, new Period(FROM, FROM).check());
  }

  @Test
  void threeHundredSixtySixDaysCountingBothEndsIsTheLongestPeriod() {
    assertEquals(366, Period.MAX_DAYS);
    assertEquals(Period.Verdict.ALLOWED, new Period(FROM, FROM.plusDays(365)).check());
    assertEquals(Period.Verdict.TOO_LONG, new Period(FROM, FROM.plusDays(366)).check());
    // Across a leap day: 2028-01-01 to 2028-12-31 is 366 days.
    assertEquals(
        Period.Verdict.ALLOWED,
        new Period(LocalDate.of(2028, 1, 1), LocalDate.of(2028, 12, 31)).check());
  }

  @Test
  void anEndBeforeTheStartIsNotOrdered() {
    assertEquals(Period.Verdict.NOT_ORDERED, new Period(FROM, FROM.minusDays(1)).check());
  }
}
