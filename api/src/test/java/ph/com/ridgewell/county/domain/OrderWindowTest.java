package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.*;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 2026-12-02 is a Wednesday. Times are Manila local, UTC+8. */
class OrderWindowTest {
  private static final ZoneId MANILA = ZoneId.of("Asia/Manila");
  private static final LocalTime EIGHT = LocalTime.of(8, 0);
  private static final LocalTime FIVE_PM = LocalTime.of(17, 0);

  private static Instant manila(String local) {
    return LocalDateTime.parse(local).atZone(MANILA).toInstant();
  }

  private static OrderWindow.State hours(String now, Set<DayOfWeek> closed) {
    return OrderWindow.state(manila(now), MANILA, EIGHT, FIVE_PM, closed);
  }

  @Test
  void closedOneMinuteBeforeTheStartAndOpenAtIt() {
    var before = hours("2026-12-02T07:59:00", Set.of());
    assertFalse(before.open());
    assertEquals(manila("2026-12-02T08:00:00"), before.opensAt());
    assertNull(before.closesAt());

    var at = hours("2026-12-02T08:00:00", Set.of());
    assertTrue(at.open());
    assertNull(at.opensAt());
    assertEquals(manila("2026-12-02T17:00:00"), at.closesAt());
  }

  @Test
  void openOneMinuteBeforeTheEndAndClosedAtIt() {
    var before = hours("2026-12-02T16:59:00", Set.of());
    assertTrue(before.open());
    assertEquals(manila("2026-12-02T17:00:00"), before.closesAt());

    var at = hours("2026-12-02T17:00:00", Set.of());
    assertFalse(at.open());
    assertEquals(manila("2026-12-03T08:00:00"), at.opensAt());
    assertNull(at.closesAt());
  }

  @Test
  void aRestrictedDayIsClosedAtAnyTimeAndOpensOnTheNextDayAtTheStart() {
    for (String time : new String[] {"00:00:00", "08:00:00", "12:00:00", "16:59:59"}) {
      var state = hours("2026-12-02T" + time, Set.of(DayOfWeek.WEDNESDAY));
      assertFalse(state.open(), time);
      assertEquals(manila("2026-12-03T08:00:00"), state.opensAt(), time);
      assertNull(state.closesAt(), time);
    }
  }

  @Test
  void opensAtSkipsRestrictedDaysAndLandsOnTheNextStart() {
    // Wednesday after the end; Thursday, Friday and Saturday are closed, so Sunday it is.
    var state =
        hours(
            "2026-12-02T18:00:00",
            Set.of(DayOfWeek.THURSDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY));
    assertFalse(state.open());
    assertEquals(manila("2026-12-06T08:00:00"), state.opensAt());

    // The same rule wraps over the end of the week.
    var wrapped =
        hours(
            "2026-12-06T12:00:00",
            Set.of(DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY));
    assertEquals(manila("2026-12-09T08:00:00"), wrapped.opensAt());
  }

  @Test
  void noHoursAndNoClosedDaysIsAlwaysOpenWithNoClosingTime() {
    for (String time : new String[] {"2026-12-02T00:00:00", "2026-12-02T23:59:59"}) {
      var state = OrderWindow.state(manila(time), MANILA, null, null, Set.of());
      assertTrue(state.open(), time);
      assertNull(state.opensAt(), time);
      assertNull(state.closesAt(), time);
    }
  }

  @Test
  void withNoHoursAClosedDayOpensAtMidnightOfTheNextOpenDay() {
    var state =
        OrderWindow.state(
            manila("2026-12-02T15:30:00"),
            MANILA,
            null,
            null,
            Set.of(DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY));
    assertFalse(state.open());
    assertEquals(manila("2026-12-04T00:00:00"), state.opensAt());
    assertNull(state.closesAt());
  }

  @Test
  void theDayIsTheBusinessDayNotTheUtcDay() {
    // 2026-12-02T17:00Z is already Thursday 01:00 in Manila.
    var state =
        OrderWindow.state(
            Instant.parse("2026-12-02T17:00:00Z"), MANILA, null, null, Set.of(DayOfWeek.THURSDAY));
    assertFalse(state.open());
    assertEquals(manila("2026-12-04T00:00:00"), state.opensAt());
  }
}
