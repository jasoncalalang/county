package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import ph.com.ridgewell.county.domain.DeliveryCalendar;
import ph.com.ridgewell.county.domain.Manila;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;

@ApplicationScoped
public class SettingsPreviews {
  @Inject Branches branches;
  @Inject Clock clock;
  @Inject DeliverySchedule schedule;
  @Inject Tenants tenants;

  /**
   * What the settings page shows for unsaved values: the delivery date of an order placed now and
   * the cut-off that applies today. No business is required; a caller with one, owner or staff,
   * gets the weekday cut-offs and days without delivery of the branch named, or of its first,
   * applied to the values. A caller without one has no branch to name.
   */
  @Transactional
  public Results.SettingsPreview preview(
      String subject, Requests.NamedBranch of, String cutoff, List<String> deliveryDays) {
    LocalTime time = Business.cutoff(cutoff);
    Set<Integer> days = new HashSet<>();
    for (String day : deliveryDays == null ? List.<String>of() : deliveryDays) {
      try {
        int value = Integer.parseInt(day.trim());
        if (value < 1 || value > 7) throw new NumberFormatException();
        days.add(value);
      } catch (NumberFormatException e) {
        throw Refusal.field("deliveryDays", "Use days 1 (Monday) to 7 (Sunday)");
      }
    }
    if (days.isEmpty()) throw Refusal.field("deliveryDays", "Choose at least one delivery day");
    Integer[] weekdays = days.toArray(Integer[]::new);
    Instant now = Times.now(clock);
    var member = tenants.member(subject);
    if (member.isEmpty() && of.id().isPresent()) throw Refusal.notFound();
    DeliveryCalendar calendar =
        member
            .map(caller -> schedule.of(branches.read(caller.tenantId(), of), time, weekdays, now))
            .orElseGet(() -> DeliverySchedule.plain(time, weekdays));
    return new Results.SettingsPreview(
        calendar.dateFor(now, Manila.ZONE), calendar.cutoffAt(now, Manila.ZONE), Manila.ZONE.getId());
  }
}
