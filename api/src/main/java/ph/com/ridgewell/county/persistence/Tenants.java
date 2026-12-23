package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import java.util.Optional;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Role;

/** The one place a verified Google subject becomes a tenant. */
@ApplicationScoped
public class Tenants {
  /**
   * The business the signed-in subject belongs to and their role in it, or nothing: the one they
   * own, else the one they are staff of. A user who somehow is both is the owner. It reads ids only
   * and takes no lock, so it can run before a service's own transaction.
   */
  @Transactional
  public Optional<Caller> member(String subject) {
    var identity = ExternalIdentity.google(subject);
    if (identity == null) return Optional.empty();
    return memberOf(identity.userId);
  }

  /** The same, for a user already known by id. */
  Optional<Caller> memberOf(long userId) {
    var owned = Business.idOwnedBy(userId);
    if (owned != null) return Optional.of(new Caller(userId, owned, Role.OWNER));
    var staffOf = StaffMember.tenantIdOf(userId);
    if (staffOf == null) return Optional.empty();
    return Optional.of(new Caller(userId, staffOf, Role.STAFF));
  }

  /** The signed-in subject's user, business and role, or 404. */
  public Caller caller(String subject) {
    return member(subject).orElseThrow(Refusal::notFound);
  }

  /**
   * The signed-in subject's business, or 404. It is read without a lock: a request that rewrites
   * the business uses {@link #lockedOf}, and one that numbers from the business row uses {@link
   * #idOf} and locks the row itself.
   */
  public Business of(String subject) {
    return load(subject, LockModeType.NONE);
  }

  /**
   * The same business, locked for writing as it is read, for a save that rewrites the row: it
   * waits for a placement or quote that holds the row and then reads what that one committed,
   * so it cannot write back the order and quote numbers it read before the wait. The business
   * is the only row it locks (ADR 0013).
   */
  public Business lockedOf(String subject) {
    return locked(caller(subject));
  }

  /**
   * The business of a caller already resolved, locked for writing as it is first read, as {@link
   * #lockedOf} locks it.
   */
  public Business locked(Caller caller) {
    Business business = Business.findById(caller.tenantId(), LockModeType.PESSIMISTIC_WRITE);
    if (business == null) throw Refusal.notFound();
    return business;
  }

  /**
   * The id of the signed-in subject's business, or 404, without loading the business. A request
   * that numbers from the business row takes its lock before it first reads it, so it needs the
   * id and not the entity.
   */
  public long idOf(String subject) {
    return caller(subject).tenantId();
  }

  /** The business by the id its member resolved to; the first read of the row, under {@code lock}. */
  private Business load(String subject, LockModeType lock) {
    long tenant = idOf(subject);
    Business business = Business.findById(tenant, lock);
    if (business == null) throw Refusal.notFound();
    return business;
  }
}
