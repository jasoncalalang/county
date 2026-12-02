package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
import ph.com.ridgewell.county.domain.Refusal;

/** The one place a verified Google subject becomes a tenant. */
@ApplicationScoped
public class Tenants {
  /** The business owned by the signed-in Google subject, or 404. */
  public Business of(String subject) {
    return owned(subject, LockModeType.NONE);
  }

  /**
   * The same business, locked for writing as it is read, for a save that rewrites the row: it
   * waits for a placement or quote that holds the row and then reads what that one committed,
   * so it cannot write back the order and quote numbers it read before the wait. The business
   * is the only row it locks (ADR 0013).
   */
  public Business lockedOf(String subject) {
    return owned(subject, LockModeType.PESSIMISTIC_WRITE);
  }

  /**
   * The id of the signed-in subject's business, or 404, without loading the business. A request
   * that numbers from the business row takes its lock before it first reads it, so it needs the
   * id and not the entity.
   */
  public long idOf(String subject) {
    var identity = ExternalIdentity.google(subject);
    var id = identity == null ? null : Business.idOwnedBy(identity.userId);
    if (id == null) throw Refusal.notFound();
    return id;
  }

  private static Business owned(String subject, LockModeType lock) {
    var identity = ExternalIdentity.google(subject);
    var business = identity == null ? null : Business.ownedBy(identity.userId, lock);
    if (business == null) throw Refusal.notFound();
    return business;
  }
}
