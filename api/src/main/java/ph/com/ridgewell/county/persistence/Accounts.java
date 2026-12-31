package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.Role;

/** Who the caller is: their user, their business and their role in it. */
@ApplicationScoped
public class Accounts {
  @Inject Branches branches;
  @Inject Tenants tenants;
  @Inject Identities identities;
  @Inject Units units;

  @Transactional
  public Results.Me me(String subject, String displayName, String email) {
    var user = identities.user(subject, displayName, email);
    var member = tenants.memberOf(user.id);
    return new Results.Me(
        subject,
        new Results.User(user.id, user.displayName, user.email),
        member.map(m -> business(m.tenantId())).orElse(null),
        member.map(Caller::role).orElse(null));
  }

  private Results.Business business(long id) {
    Business business = Business.findById(id);
    return BusinessResults.of(business, branches.first(id));
  }

  @Transactional
  public Results.Business create(String subject, Requests.Settings input) {
    var user = identities.user(subject, null, null);
    var business = new Business();
    business.ownerUserId = user.id;
    business.applySettings(input);
    if (tenants.memberOf(user.id).isPresent())
      throw Refusal.conflict("You already belong to a business");
    business.persist();
    units.seed(business.id);
    return BusinessResults.of(business, branches.first(business.id));
  }
}
