package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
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

  /**
   * The same business, locked for writing as it is read, for a save that rewrites the row: it
   * waits for a placement or quote that holds the row and then reads what that one committed,
   * so it cannot write back the order and quote numbers it read before the wait. The business
   * is the only row it locks (ADR 0013).
   */
  public Business lockedOf(String subject) {
    var identity = ExternalIdentity.google(subject);
    var business =
        identity == null ? null : Business.ownedBy(identity.userId, LockModeType.PESSIMISTIC_WRITE);
    if (business == null) throw Refusal.notFound();
    return business;
  }
}
