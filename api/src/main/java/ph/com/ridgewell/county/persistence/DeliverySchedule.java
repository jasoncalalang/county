package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import ph.com.ridgewell.county.domain.DeliveryCalendar;

/**
 * The one place a branch's delivery calendar is read for dating an order (plan PI7): placing,
 * a quote's estimate, accepting a quote and the price list all ask it.
 */
@ApplicationScoped
class DeliverySchedule {
  /**
   * The calendar that dates an order of this reseller placed at {@code now}: the branch's
   * cut-off, the cut-offs of weekdays that have their own, the reseller's delivery days among the
   * branch's, and the days without delivery after today. It takes no lock: a placement or quote
   * asks after it holds the reseller and business rows, so it reads every save committed before
   * it.
   */
  DeliveryCalendar of(Branch branch, Reseller reseller, Instant now) {
    return calendar(
        branch,
        branch.cutoff,
        DeliveryCalendar.effectiveDays(
            weekdays(branch.deliveryDays), weekdays(reseller.deliveryDays)),
        now);
  }

  /**
   * The calendar of a branch with another cut-off and other delivery days, such as the unsaved
   * values of the settings form: its weekday cut-offs and days without delivery still apply.
   */
  DeliveryCalendar of(Branch branch, LocalTime cutoff, Integer[] deliveryDays, Instant now) {
    return calendar(branch, cutoff, weekdays(deliveryDays), now);
  }

  private static DeliveryCalendar calendar(
      Branch branch, LocalTime cutoff, Set<DayOfWeek> days, Instant now) {
    return new DeliveryCalendar(
        cutoff, cutoffsOf(branch), days, blackoutsAfter(branch, Quotes.today(now)));
  }

  private static Map<DayOfWeek, LocalTime> cutoffsOf(Branch branch) {
    Map<DayOfWeek, LocalTime> cutoffs = new EnumMap<>(DayOfWeek.class);
    for (CutoffOverride row :
        CutoffOverride.<CutoffOverride>list(
            "tenantId = ?1 and branchId = ?2", branch.tenantId, branch.id))
      cutoffs.put(DayOfWeek.of(row.dayOfWeek), row.cutoff);
    return cutoffs;
  }

  private static Set<LocalDate> blackoutsAfter(Branch branch, LocalDate today) {
    return new HashSet<>(
        DeliveryBlackout.getEntityManager()
            .createQuery(
                "select b.blackoutDate from DeliveryBlackout b"
                    + " where b.tenantId = ?1 and b.branchId = ?2 and b.blackoutDate > ?3",
                LocalDate.class)
            .setParameter(1, branch.tenantId)
            .setParameter(2, branch.id)
            .setParameter(3, today)
            .getResultList());
  }

  /** A calendar of one cut-off and the delivery days, with no weekday cut-offs and no closed days. */
  static DeliveryCalendar plain(LocalTime cutoff, Integer[] deliveryDays) {
    return new DeliveryCalendar(cutoff, Map.of(), weekdays(deliveryDays), Set.of());
  }

  /** Weekdays stored as 1 Monday to 7 Sunday. */
  static Set<DayOfWeek> weekdays(Integer[] days) {
    Set<DayOfWeek> weekdays = EnumSet.noneOf(DayOfWeek.class);
    for (Integer d : days) weekdays.add(DayOfWeek.of(d));
    return weekdays;
  }
}
