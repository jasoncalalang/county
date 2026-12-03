package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.LocalTime;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;

@ApplicationScoped
public class Owners {
  @Inject Tenants tenants;

  @Transactional
  public Results.Business settings(String subject) {
    return BusinessResults.of(tenants.of(subject));
  }

  @Transactional
  public Results.Business saveSettings(String subject, Requests.Settings input) {
    var business = tenants.lockedOf(subject);
    apply(business, input);
    Business.flush();
    return BusinessResults.of(business);
  }

  static void apply(Business business, Requests.Settings input) {
    business.name = input.name().trim();
    business.cutoff = cutoff(input.cutoff());
    business.deliveryDays = input.deliveryDays().toArray(Integer[]::new);
  }

  /** A cut-off time such as {@code 16:00}, or a field error. */
  static LocalTime cutoff(String value) {
    try {
      return LocalTime.parse(value);
    } catch (java.time.DateTimeException | NullPointerException e) {
      throw Refusal.field("cutoff", "Enter a time such as 16:00");
    }
  }
}
