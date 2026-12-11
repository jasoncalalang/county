package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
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
    business.applySettings(input);
    Business.flush();
    return BusinessResults.of(business);
  }
}
