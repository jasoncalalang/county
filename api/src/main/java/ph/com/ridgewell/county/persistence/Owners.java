package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import ph.com.ridgewell.county.domain.Results;

@ApplicationScoped
public class Owners {
  @Inject Tenants tenants;

  @Transactional
  public Results.Business settings(String subject) {
    return BusinessResults.of(tenants.of(subject));
  }
}
