package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.*;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The delivery calendar's rule (plan PI7, section 1): the cut-off of today's weekday, else the
 * business's; the earliest date after it; the first of the reseller's delivery days on or after it
 * that is not a day without delivery. Instants are Manila local times of the week of Mon
 * 2026-11-16.
 */
class DeliveryCalendarTest {
  private static final ZoneId MANILA = ZoneId.of("Asia/Manila");
  private static final LocalTime FOUR_PM = LocalTime.of(16, 0);
  private static final Set<DayOfWeek> MON_SAT = EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.SATURDAY);
  private static final Set<DayOfWeek> EVERY_DAY = EnumSet.allOf(DayOfWeek.class);

  private static Instant at(String local) {
    return LocalDateTime.parse(local).atZone(MANILA).toInstant();
  }

  private static LocalDate date(String value) {
    return LocalDate.parse(value);
  }

  private static DeliveryCalendar plain(Set<DayOfWeek> days) {
    return new DeliveryCalendar(FOUR_PM, Map.of(), days, Set.of());
  }

  private static DeliveryCalendar closed(Set<DayOfWeek> days, String... dates) {
    Set<LocalDate> blackouts = new HashSet<>();
    for (String d : dates) blackouts.add(date(d));
    return new DeliveryCalendar(FOUR_PM, Map.of(), days, blackouts);
  }

  private static DeliveryCalendar cutoff(Set<DayOfWeek> days, DayOfWeek day, String time) {
    return new DeliveryCalendar(FOUR_PM, Map.of(day, LocalTime.parse(time)), days, Set.of());
  }

  // D1
  @Test
  void withNoCutoffsAndNoDaysWithoutDeliveryItGivesBothTablesOfSpec51() {
    var monSat = plain(MON_SAT);
    assertEquals(date("2026-11-17"), monSat.dateFor(at("2026-11-16T10:00"), MANILA));
    assertEquals(date("2026-11-17"), monSat.dateFor(at("2026-11-16T15:59"), MANILA));
    assertEquals(date("2026-11-18"), monSat.dateFor(at("2026-11-16T16:00"), MANILA));
    assertEquals(date("2026-11-16"), monSat.dateFor(at("2026-11-14T10:00"), MANILA));
    assertEquals(date("2026-11-16"), monSat.dateFor(at("2026-11-14T16:30"), MANILA));
    var mwf = plain(EnumSet.of(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY));
    assertEquals(date("2026-11-18"), mwf.dateFor(at("2026-11-16T10:00"), MANILA));
    assertEquals(date("2026-11-18"), mwf.dateFor(at("2026-11-16T16:00"), MANILA));
    assertEquals(date("2026-11-20"), mwf.dateFor(at("2026-11-18T15:59"), MANILA));
    assertEquals(date("2026-11-23"), mwf.dateFor(at("2026-11-20T16:00"), MANILA));
  }

  // D2
  @Test
  void aDayWithoutDeliveryIsSkippedLikeADayTheBusinessDoesNotDeliverOn() {
    assertEquals(
        date("2026-11-18"), closed(MON_SAT, "2026-11-17").dateFor(at("2026-11-16T10:00"), MANILA));
    assertEquals(
        date("2026-11-19"),
        closed(MON_SAT, "2026-11-17", "2026-11-18").dateFor(at("2026-11-16T10:00"), MANILA));
    assertEquals(
        date("2026-11-23"), closed(MON_SAT, "2026-11-21").dateFor(at("2026-11-20T10:00"), MANILA));
    assertEquals(
        date("2026-12-31"),
        closed(MON_SAT).dateFor(at("2026-12-30T10:00"), MANILA),
        "without the days, 31 Dec");
    assertEquals(
        date("2027-01-02"),
        closed(MON_SAT, "2026-12-31", "2027-01-01").dateFor(at("2026-12-30T10:00"), MANILA));
  }

  // D2
  @Test
  void aClosedSundayAClosedTodayAndAClosedPastDayChangeNothing() {
    assertEquals(
        date("2026-11-23"), closed(MON_SAT, "2026-11-22").dateFor(at("2026-11-21T10:00"), MANILA));
    assertEquals(
        date("2026-11-17"), closed(MON_SAT, "2026-11-16").dateFor(at("2026-11-16T10:00"), MANILA));
    assertEquals(
        date("2026-11-17"), closed(MON_SAT, "2026-11-13").dateFor(at("2026-11-16T10:00"), MANILA));
  }

  // D3
  @Test
  void aWeekdaysCutoffReplacesTheBusinessesForOrdersPlacedThatWeekday() {
    var friNoon = cutoff(MON_SAT, DayOfWeek.FRIDAY, "12:00");
    assertEquals(date("2026-11-21"), friNoon.dateFor(at("2026-11-20T11:59:59.999999"), MANILA));
    assertEquals(date("2026-11-23"), friNoon.dateFor(at("2026-11-20T12:00"), MANILA));
    assertEquals(date("2026-11-20"), friNoon.dateFor(at("2026-11-19T15:59"), MANILA));
    var friSixPm = cutoff(MON_SAT, DayOfWeek.FRIDAY, "18:00");
    assertEquals(date("2026-11-21"), friSixPm.dateFor(at("2026-11-20T17:00"), MANILA));
  }

  // D3
  @Test
  void theCutoffThatAppliesIsTheWeekdaysElseTheBusinesses() {
    var friNoon = cutoff(MON_SAT, DayOfWeek.FRIDAY, "12:00");
    assertEquals(LocalTime.NOON, friNoon.cutoffAt(at("2026-11-20T08:00"), MANILA));
    assertEquals(FOUR_PM, friNoon.cutoffAt(at("2026-11-19T08:00"), MANILA));
    assertEquals(FOUR_PM, plain(MON_SAT).cutoffAt(at("2026-11-20T08:00"), MANILA));
  }

  // D4
  @Test
  void theManilaDayDecidesWhichCutoffApplies() {
    var satSixAm = cutoff(EVERY_DAY, DayOfWeek.SATURDAY, "06:00");
    // Sat 07:00 in Manila is still Friday in UTC.
    assertEquals(date("2026-11-23"), satSixAm.dateFor(at("2026-11-21T07:00"), MANILA));
    assertEquals(date("2026-11-22"), satSixAm.dateFor(at("2026-11-21T05:59:59.999999"), MANILA));
    var satMidnight = cutoff(EVERY_DAY, DayOfWeek.SATURDAY, "00:00");
    assertEquals(date("2026-11-22"), satMidnight.dateFor(at("2026-11-20T23:59:59.999999"), MANILA));
    assertEquals(date("2026-11-23"), satMidnight.dateFor(at("2026-11-21T00:00:00"), MANILA));
  }

  // D5
  @Test
  void aResellersDaysLimitTheBusinessesAndNeverLeaveNone() {
    var wed = EnumSet.of(DayOfWeek.WEDNESDAY);
    assertEquals(MON_SAT, DeliveryCalendar.effectiveDays(MON_SAT, Set.of()));
    assertEquals(wed, DeliveryCalendar.effectiveDays(MON_SAT, wed));
    assertEquals(
        EnumSet.of(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY),
        DeliveryCalendar.effectiveDays(
            MON_SAT, EnumSet.of(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)));
    assertEquals(MON_SAT, DeliveryCalendar.effectiveDays(MON_SAT, EnumSet.of(DayOfWeek.SUNDAY)));
  }

  // D6
  @Test
  void sevenHundredThirtyTwoDaysWithoutDeliveryInARowGiveTheFirstDeliveryDayAfterThem() {
    Set<LocalDate> blackouts = new HashSet<>();
    LocalDate tomorrow = date("2026-11-17");
    for (int i = 0; i < 732; i++) blackouts.add(tomorrow.plusDays(i));
    var calendar = new DeliveryCalendar(FOUR_PM, Map.of(), MON_SAT, blackouts);
    LocalDate after = tomorrow.plusDays(732);
    while (after.getDayOfWeek() == DayOfWeek.SUNDAY) after = after.plusDays(1);
    assertEquals(after, calendar.dateFor(at("2026-11-16T10:00"), MANILA));
  }

  // D6
  @Test
  void aMissingArgumentNoDaysAndANullDayAreRefused() {
    Set<DayOfWeek> withNull = new HashSet<>();
    withNull.add(null);
    Map<DayOfWeek, LocalTime> nullCutoff = new HashMap<>();
    nullCutoff.put(DayOfWeek.FRIDAY, null);
    Set<LocalDate> nullDate = new HashSet<>();
    nullDate.add(null);
    assertThrows(
        IllegalArgumentException.class,
        () -> new DeliveryCalendar(null, Map.of(), MON_SAT, Set.of()));
    assertThrows(
        IllegalArgumentException.class, () -> new DeliveryCalendar(FOUR_PM, null, MON_SAT, Set.of()));
    assertThrows(
        IllegalArgumentException.class, () -> new DeliveryCalendar(FOUR_PM, Map.of(), null, Set.of()));
    assertThrows(
        IllegalArgumentException.class, () -> new DeliveryCalendar(FOUR_PM, Map.of(), MON_SAT, null));
    assertThrows(
        IllegalArgumentException.class,
        () -> new DeliveryCalendar(FOUR_PM, Map.of(), Set.of(), Set.of()));
    assertThrows(
        IllegalArgumentException.class,
        () -> new DeliveryCalendar(FOUR_PM, Map.of(), withNull, Set.of()));
    assertThrows(
        IllegalArgumentException.class,
        () -> new DeliveryCalendar(FOUR_PM, nullCutoff, MON_SAT, Set.of()));
    assertThrows(
        IllegalArgumentException.class,
        () -> new DeliveryCalendar(FOUR_PM, Map.of(), MON_SAT, nullDate));
    var calendar = plain(MON_SAT);
    assertThrows(IllegalArgumentException.class, () -> calendar.dateFor(null, MANILA));
    assertThrows(IllegalArgumentException.class, () -> calendar.dateFor(Instant.EPOCH, null));
    assertThrows(IllegalArgumentException.class, () -> calendar.cutoffAt(null, MANILA));
    assertThrows(
        IllegalArgumentException.class, () -> DeliveryCalendar.effectiveDays(null, Set.of()));
    assertThrows(
        IllegalArgumentException.class, () -> DeliveryCalendar.effectiveDays(MON_SAT, null));
    assertThrows(
        IllegalArgumentException.class, () -> DeliveryCalendar.effectiveDays(Set.of(), Set.of()));
  }
}
