package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import ph.com.ridgewell.county.domain.Refusal;

/**
 * The user behind a verified Google subject. It takes the per-identity advisory lock first, so a
 * first sign-in, creating a business and joining one by the same identity run one after the other.
 */
@ApplicationScoped
public class Identities {
  // Authentication has already verified the Google token. Profile fields are
  // descriptive only: email is never an account-linking or authorization key. It is also where a
  // member's own notifications go while they have that on (ADR 0028).
  AppUser user(String subject, String name, String email) {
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
}
