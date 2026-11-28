package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import ph.com.ridgewell.county.domain.Refusal;

/** The one place a verified Google subject becomes a tenant. */
@ApplicationScoped
public class Tenants {
  /** The business owned by the signed-in Google subject, or 404. */
  public Business of(String subject) {
    var identity = ExternalIdentity.google(subject);
    var business = identity == null ? null : Business.ownedBy(identity.userId);
    if (business == null) throw Refusal.notFound();
    return business;
  }
}
