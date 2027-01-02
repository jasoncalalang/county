package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.HashSet;
import java.util.Set;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.AuditChanges;
import ph.com.ridgewell.county.domain.Manila;
import ph.com.ridgewell.county.domain.OrderWindow;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;

/**
 * The owner's ordering hours and closed days. A save takes the business row for writing before it
 * reads it (the only row it locks, ADR 0013), so it waits for a placement that holds that row and
 * then reads what that one committed; the new window applies to the next placement.
 */
@ApplicationScoped
public class OrderWindows {
  private static final String TIME = "Enter a time such as 08:00";
  /** Hours and minutes, as the dashboard sends them: no seconds, no fractions. */
  private static final DateTimeFormatter HOUR_MINUTE =
      DateTimeFormatter.ofPattern("HH:mm").withResolverStyle(ResolverStyle.STRICT);

  @Inject AuditLog auditLog;
  @Inject Branches branches;
  @Inject Clock clock;
  @Inject Tenants tenants;

  /** Saves the hours and closed days and records order_window_changed with what differs, if any. */
  @Transactional
  public Results.Business save(String subject, Requests.OrderWindow input) {
    var caller = tenants.caller(subject);
    var business = tenants.locked(caller);
    var first = branches.first(caller.tenantId());
    var before = BusinessResults.of(business, first);
    LocalTime start = time(input.start(), "start");
    LocalTime end = time(input.end(), "end");
    if ((start == null) != (end == null))
      throw Refusal.field(
          start == null ? "start" : "end", "Enter both a start and an end time, or neither");
    if (start != null && !start.isBefore(end))
      throw Refusal.field("end", "Use an end time after the start time");
    business.orderWindowStart = start;
    business.orderWindowEnd = end;
    business.restrictedDays = input.restrictedDays().stream().sorted().toArray(Integer[]::new);
    Business.flush();
    var after = BusinessResults.of(business, first);
    auditLog.recordIfChanged(
        caller,
        Times.now(clock),
        Audit.Action.ORDER_WINDOW_CHANGED,
        Audit.Target.business(),
        AuditChanges.orderWindow(before, after));
    return after;
  }

  /** Refuses a placement at {@code now} when ordering is closed. */
  void check(Business business, Instant now) {
    if (!state(business, now).open()) throw Refusal.invalid("Ordering is closed");
  }

  OrderWindow.State state(Business business, Instant now) {
    Set<DayOfWeek> closed = new HashSet<>();
    for (Integer day : business.restrictedDays) closed.add(DayOfWeek.of(day));
    return OrderWindow.state(
        now, Manila.ZONE, business.orderWindowStart, business.orderWindowEnd, closed);
  }

  /** A time such as {@code 08:00}, hours and minutes only, or null when none was sent. */
  private static LocalTime time(String value, String field) {
    if (value == null) return null;
    try {
      return LocalTime.parse(value, HOUR_MINUTE);
    } catch (DateTimeException e) {
      throw Refusal.field(field, TIME);
    }
  }
}
