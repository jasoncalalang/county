package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import io.quarkus.panache.common.Sort;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.AuditChanges;
import ph.com.ridgewell.county.domain.BlackoutDates;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;

/**
 * The delivery calendar of a branch of the business (plan PI7, ADR 0024): the cut-offs of
 * weekdays that have their own, the days without delivery and a reseller's own delivery days. The
 * tenant comes from the verified subject. A save of the cut-offs or of a day takes the business row
 * for writing before it reads anything (the only row it locks, ADR 0013), so it waits for a
 * placement or quote that holds the row, and the next one reads what it committed; a save of a
 * reseller's days locks only that reseller. Each reads the clock once, after its lock, and records
 * the change in the audit log.
 */
@ApplicationScoped
public class DeliveryCalendars {
  @Inject AuditLog auditLog;
  @Inject Branches branches;
  @Inject Clock clock;
  @Inject Resellers resellers;
  @Inject Tenants tenants;

  /** A branch's calendar as the owner's Settings screen reads it. */
  @Transactional
  public Results.DeliveryCalendar view(String subject, Requests.NamedBranch of) {
    return calendar(
        branches.read(tenants.caller(subject).tenantId(), of), Quotes.today(Times.now(clock)));
  }

  /** Replaces every weekday cut-off; a weekday given twice is refused on {@code cutoffs}. */
  @Transactional
  public Results.DeliveryCalendar saveCutoffs(
      String subject, Requests.NamedBranch of, List<Requests.DayCutoff> cutoffs) {
    var caller = tenants.caller(subject);
    tenants.locked(caller);
    Instant now = Times.now(clock);
    Map<Integer, LocalTime> byDay = new TreeMap<>();
    for (var cutoff : cutoffs)
      if (byDay.put(cutoff.day(), LocalTime.parse(cutoff.cutoff())) != null)
        throw Refusal.field("cutoffs", "Give each day one cut-off");
    var branch = branches.toChange(caller.tenantId(), of);
    LocalDate today = Quotes.today(now);
    var before = calendar(branch, today);
    CutoffOverride.delete("tenantId = ?1 and branchId = ?2", branch.tenantId, branch.id);
    byDay.forEach((day, time) -> add(branch, day, time));
    CutoffOverride.flush();
    var after = calendar(branch, today);
    auditLog.recordAtIfChanged(
        branch.id,
        caller,
        now,
        Audit.Action.DAY_CUTOFFS_CHANGED,
        Audit.Target.business(),
        AuditChanges.dayCutoffs(before, after));
    return after;
  }

  /**
   * Makes {@code date} a day without delivery with this note, trimmed, or gives the day it already
   * is the note. The date is today in Manila to two years ahead. Only a new day is recorded: the
   * note is never recorded, so a renamed day changes nothing the log holds.
   */
  @Transactional
  public Results.DeliveryCalendar setBlackout(
      String subject, Requests.NamedBranch of, String date, String label) {
    var caller = tenants.caller(subject);
    tenants.locked(caller);
    Instant now = Times.now(clock);
    LocalDate today = Quotes.today(now);
    LocalDate day = Orders.date(date);
    switch (BlackoutDates.check(day, today)) {
      case PAST -> throw Refusal.field("date", "Choose today or a later day");
      case TOO_FAR -> throw Refusal.field("date", "Choose a day within the next two years");
      case ALLOWED -> {}
    }
    var branch = branches.toChange(caller.tenantId(), of);
    var existing =
        DeliveryBlackout.<DeliveryBlackout>find(
                "tenantId = ?1 and branchId = ?2 and blackoutDate = ?3",
                branch.tenantId,
                branch.id,
                day)
            .firstResultOptional();
    var row = existing.orElseGet(DeliveryBlackout::new);
    row.tenantId = branch.tenantId;
    row.branchId = branch.id;
    row.blackoutDate = day;
    row.label = label == null ? "" : label.trim();
    if (existing.isEmpty()) row.persist();
    DeliveryBlackout.flush();
    auditLog.recordAtIfChanged(
        branch.id,
        caller,
        now,
        Audit.Action.DELIVERY_BLACKOUT_SET,
        Audit.Target.business(),
        existing.isEmpty() ? AuditChanges.blackoutSet(day) : List.of());
    return calendar(branch, today);
  }

  /**
   * Makes {@code date} a delivery day again. A date that is not listed is 404: one that is not a
   * day without delivery, or one before today in Manila, which stays as it is.
   */
  @Transactional
  public void removeBlackout(String subject, Requests.NamedBranch of, String date) {
    var caller = tenants.caller(subject);
    tenants.locked(caller);
    Instant now = Times.now(clock);
    LocalDate day = Orders.date(date);
    var branch = branches.toChange(caller.tenantId(), of);
    if (day.isBefore(Quotes.today(now))
        || DeliveryBlackout.delete(
                "tenantId = ?1 and branchId = ?2 and blackoutDate = ?3",
                branch.tenantId,
                branch.id,
                day)
            == 0) throw Refusal.notFound();
    auditLog.recordAtIfChanged(
        branch.id,
        caller,
        now,
        Audit.Action.DELIVERY_BLACKOUT_REMOVED,
        Audit.Target.business(),
        AuditChanges.blackoutRemoved(day));
  }

  /** Gives a new branch the weekday cut-offs of another and its days without delivery to come. */
  void copy(Branch from, Branch to, LocalDate today) {
    var calendar = calendar(from, today);
    calendar.cutoffs().forEach(cutoff -> add(to, cutoff.day(), cutoff.cutoff()));
    for (var day : calendar.blackouts()) {
      var row = new DeliveryBlackout();
      row.tenantId = to.tenantId;
      row.branchId = to.id;
      row.blackoutDate = day.date();
      row.label = day.label();
      row.persist();
    }
    DeliveryBlackout.flush();
  }

  private static void add(Branch branch, int day, LocalTime cutoff) {
    var row = new CutoffOverride();
    row.tenantId = branch.tenantId;
    row.branchId = branch.id;
    row.dayOfWeek = day;
    row.cutoff = cutoff;
    row.persist();
  }

  /**
   * Limits a reseller to these of their branch's delivery days, stored ascending; none clears
   * them. Locks only the reseller (the first lock, ADR 0013): the branch is read without one,
   * so a save never waits for a placement. A reseller of another business is 404.
   */
  @Transactional
  public Results.Reseller saveResellerDays(String subject, long resellerId, Set<Integer> days) {
    var caller = tenants.caller(subject);
    var reseller =
        Reseller.inTenant(caller.tenantId(), resellerId, PESSIMISTIC_WRITE)
            .orElseThrow(Refusal::notFound);
    if (!Arrays.asList(branches.of(reseller).deliveryDays).containsAll(days))
      throw Refusal.field("deliveryDays", "Choose from the days you deliver");
    var before = resellers.view(reseller, null);
    reseller.deliveryDays = days.stream().sorted().toArray(Integer[]::new);
    Reseller.flush();
    var after = resellers.view(reseller, null);
    auditLog.recordIfChanged(
        caller,
        Times.now(clock),
        Audit.Action.RESELLER_DELIVERY_DAYS_CHANGED,
        Audit.Target.reseller(resellerId),
        AuditChanges.resellerDays(before, after));
    return after;
  }

  /**
   * The cut-offs by weekday, and the days without delivery from today on by date, each with the
   * count of the branch's placed and confirmed orders due on it.
   */
  private static Results.DeliveryCalendar calendar(Branch branch, LocalDate today) {
    List<DeliveryBlackout> days =
        DeliveryBlackout.list(
            "tenantId = ?1 and branchId = ?2 and blackoutDate >= ?3",
            Sort.by("blackoutDate"),
            branch.tenantId,
            branch.id,
            today);
    Map<LocalDate, Long> open =
        openOrders(branch, days.stream().map(d -> d.blackoutDate).toList());
    return new Results.DeliveryCalendar(
        CutoffOverride.<CutoffOverride>list(
                "tenantId = ?1 and branchId = ?2",
                Sort.by("dayOfWeek"),
                branch.tenantId,
                branch.id)
            .stream()
            .map(row -> new Results.DayCutoff(row.dayOfWeek, row.cutoff))
            .toList(),
        days.stream()
            .map(d -> new Results.Blackout(d.blackoutDate, d.label, open.getOrDefault(d.blackoutDate, 0L)))
            .toList());
  }

  /** How many placed and confirmed orders of the branch are due on each of these dates. */
  private static Map<LocalDate, Long> openOrders(Branch branch, List<LocalDate> dates) {
    Map<LocalDate, Long> counts = new HashMap<>();
    if (dates.isEmpty()) return counts;
    for (Object[] row :
        SalesOrder.getEntityManager()
            .createQuery(
                "select o.deliveryDate, count(o) from SalesOrder o where o.tenantId = ?1"
                    + " and o.branchId = ?2 and o.deliveryDate in ?3 and o.status in ?4"
                    + " group by o.deliveryDate",
                Object[].class)
            .setParameter(1, branch.tenantId)
            .setParameter(2, branch.id)
            .setParameter(3, dates)
            .setParameter(4, SalesOrder.OPEN)
            .getResultList()) counts.put((LocalDate) row[0], (Long) row[1]);
    return counts;
  }
}
