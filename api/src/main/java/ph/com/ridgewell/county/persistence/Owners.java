package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;

@ApplicationScoped
public class Owners {
  @Inject Branches branches;
  @Inject Tenants tenants;

  /** The business, with the cut-off and delivery days of the branch named, or of the first. */
  @Transactional
  public Results.Business settings(String subject, Requests.NamedBranch of) {
    var business = tenants.of(subject);
    return BusinessResults.of(business, branches.read(business.id, of));
  }
}
