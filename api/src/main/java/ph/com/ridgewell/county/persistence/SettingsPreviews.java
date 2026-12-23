package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Clock;
import java.time.LocalTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Results;

@ApplicationScoped
public class SettingsPreviews {
  @Inject Clock clock;

  /** What the settings page shows for unsaved values: no business is required. */
  public Results.SettingsPreview preview(String cutoff, List<String> deliveryDays) {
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
    return new Results.SettingsPreview(
        DeliverySchedule.plain(time, days.toArray(Integer[]::new))
            .dateFor(Times.now(clock), Orders.ZONE),
        Orders.ZONE.getId());
  }
}
