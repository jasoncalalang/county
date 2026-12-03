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
  @Inject Tenants tenants;

  // Authentication has already verified the Google token. Profile fields are
  // descriptive only: email is never an account-linking or authorization key.
  private static AppUser user(String subject, String name, String email) {
    if (subject == null || subject.isBlank()) throw Refusal.unauthenticated();
    // Serialize first-sign-in provisioning for this identity. Hash collisions merely
    // serialize unrelated identities; the composite primary key is authoritative.
    AppUser.getEntityManager()
        .createNativeQuery("SELECT count(*) FROM pg_advisory_xact_lock(hashtextextended(?1,0))")
        .setParameter(1, ExternalIdentity.GOOGLE + ":" + subject)
        .getSingleResult();
    var identity = ExternalIdentity.google(subject);
    if (identity == null) {
      var created = new AppUser();
      created.displayName = name;
      created.email = email;
      created.persist();
      identity = new ExternalIdentity();
      identity.provider = ExternalIdentity.GOOGLE;
      identity.subject = subject;
      identity.userId = created.id;
      identity.persist();
      return created;
    }
    AppUser existing = AppUser.findById(identity.userId);
    if (name != null) existing.displayName = name;
    if (email != null) existing.email = email;
    return existing;
  }

  @Transactional
  public Results.Me me(String subject, String displayName, String email) {
    var user = user(subject, displayName, email);
    var member = tenants.memberOf(user.id);
    return new Results.Me(
        subject,
        new Results.User(user.id, user.displayName, user.email),
        member.map(m -> business(m.tenantId())).orElse(null),
        member.map(Caller::role).orElse(null));
  }

  private static Results.Business business(long id) {
    Business business = Business.findById(id);
    return BusinessResults.of(business);
  }

  @Transactional
  public Results.Business create(String subject, Requests.Settings input) {
    var user = user(subject, null, null);
    var business = new Business();
    business.ownerUserId = user.id;
    Owners.apply(business, input);
    if (tenants.memberOf(user.id).isPresent())
      throw Refusal.conflict("You already belong to a business");
    business.persist();
    return BusinessResults.of(business);
  }
}
