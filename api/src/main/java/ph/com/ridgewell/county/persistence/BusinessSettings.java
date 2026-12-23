package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;

/**
 * The owner's save of the business's name, cut-off and delivery days. It locks the business row as
 * it first reads it (the only row it locks, ADR 0013), so it waits for a placement or quote that
 * holds the row and cannot write back the numbers it read before the wait.
 */
@ApplicationScoped
public class BusinessSettings {
  @Inject Tenants tenants;

  @Transactional
  public Results.Business save(String subject, Requests.Settings input) {
    var business = tenants.lockedOf(subject);
    business.applySettings(input);
    Business.flush();
    return BusinessResults.of(business);
  }
}
