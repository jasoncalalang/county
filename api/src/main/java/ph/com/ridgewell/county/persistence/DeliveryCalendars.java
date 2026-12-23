package ph.com.ridgewell.county.persistence;

import io.quarkus.panache.common.Sort;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.AuditChanges;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;

/**
 * The owner's delivery calendar (plan PI7): the cut-offs of weekdays that have their own and the
 * days without delivery. The tenant comes from the verified subject. A save takes the business row
 * for writing before it reads anything (the only row it locks, ADR 0013), so it waits for a
 * placement or quote that holds the row, and the next one reads what it committed; it reads the
 * clock once, after that lock, and records the change in the audit log.
 */
@ApplicationScoped
public class DeliveryCalendars {
  @Inject AuditLog auditLog;
  @Inject Clock clock;
  @Inject Tenants tenants;

  /** The calendar as the owner's Settings screen reads it. */
  @Transactional
  public Results.DeliveryCalendar view(String subject) {
    return calendar(tenants.of(subject).id);
  }

  /** Replaces every weekday cut-off; a weekday given twice is refused on {@code cutoffs}. */
  @Transactional
  public Results.DeliveryCalendar saveCutoffs(String subject, List<Requests.DayCutoff> cutoffs) {
    var caller = tenants.caller(subject);
    tenants.locked(caller);
    Instant now = Times.now(clock);
    Map<Integer, LocalTime> byDay = new TreeMap<>();
    for (var cutoff : cutoffs)
      if (byDay.put(cutoff.day(), LocalTime.parse(cutoff.cutoff())) != null)
        throw Refusal.field("cutoffs", "Give each day one cut-off");
    long tenant = caller.tenantId();
    var before = calendar(tenant);
    CutoffOverride.delete("tenantId = ?1", tenant);
    byDay.forEach(
        (day, time) -> {
          var row = new CutoffOverride();
          row.tenantId = tenant;
          row.dayOfWeek = day;
          row.cutoff = time;
          row.persist();
        });
    CutoffOverride.flush();
    var after = calendar(tenant);
    auditLog.recordIfChanged(
        caller,
        now,
        Audit.Action.DAY_CUTOFFS_CHANGED,
        Audit.Target.business(),
        AuditChanges.dayCutoffs(before, after));
    return after;
  }

  /** The cut-offs by weekday. The days without delivery are listed once they can be saved. */
  private static Results.DeliveryCalendar calendar(long tenant) {
    return new Results.DeliveryCalendar(
        CutoffOverride.<CutoffOverride>list("tenantId = ?1", Sort.by("dayOfWeek"), tenant).stream()
            .map(row -> new Results.DayCutoff(row.dayOfWeek, row.cutoff))
            .toList(),
        List.of());
  }
}
