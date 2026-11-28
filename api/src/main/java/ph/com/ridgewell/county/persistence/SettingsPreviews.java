package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Clock;
import java.time.LocalTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.api.Views;

@ApplicationScoped
public class SettingsPreviews {
  @Inject Clock clock;

  /** What the settings page shows for unsaved values: no business is required. */
  public Views.SettingsPreview preview(String cutoff, List<String> deliveryDays) {
    LocalTime time = Owners.cutoff(cutoff);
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
    return new Views.SettingsPreview(
        Orders.delivery(time, days.toArray(Integer[]::new), Times.now(clock)).toString(),
        Orders.ZONE.getId());
  }
}
