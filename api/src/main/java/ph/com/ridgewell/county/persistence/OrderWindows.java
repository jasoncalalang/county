package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.util.HashSet;
import java.util.Set;
import ph.com.ridgewell.county.domain.OrderWindow;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;

/**
 * The owner's ordering hours and closed days. It takes no explicit lock: like {@code PUT
 * /settings}, its UPDATE waits on the business row, so a placement that holds that row for writing
 * finishes first and the new window applies to the next one.
 */
@ApplicationScoped
public class OrderWindows {
  private static final String TIME = "Enter a time such as 08:00";

  @Inject Tenants tenants;

  @Transactional
  public Results.Business save(String subject, Requests.OrderWindow input) {
    var business = tenants.of(subject);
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
    return BusinessResults.of(business);
  }

  /** Refuses a placement at {@code now} when ordering is closed. */
  void check(Business business, Instant now) {
    if (!state(business, now).open()) throw Refusal.invalid("Ordering is closed");
  }

  private static OrderWindow.State state(Business business, Instant now) {
    Set<DayOfWeek> closed = new HashSet<>();
    for (Integer day : business.restrictedDays) closed.add(DayOfWeek.of(day));
    return OrderWindow.state(
        now, Orders.ZONE, business.orderWindowStart, business.orderWindowEnd, closed);
  }

  /** A time such as {@code 08:00}, or null when none was sent. */
  private static LocalTime time(String value, String field) {
    if (value == null) return null;
    try {
      return LocalTime.parse(value);
    } catch (DateTimeException e) {
      throw Refusal.field(field, TIME);
    }
  }
}
