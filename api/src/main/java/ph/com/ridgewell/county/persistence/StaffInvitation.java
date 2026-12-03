package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.Optional;

/**
 * An address the owner invited to join as staff. It holds the address, who invited it and when it
 * expires, and no token. The row is deleted when the person joins and when the owner cancels it.
 */
@Entity
@Table(name = "staff_invitation")
public class StaffInvitation extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  /** Canonical: trimmed, lower-case, plain ASCII. */
  public String email;

  @Column(name = "invited_by_user_id")
  public long invitedByUserId;

  @Column(name = "invited_at")
  public Instant invitedAt;

  @Column(name = "expires_at")
  public Instant expiresAt;

  /** The business's invitation for an address, locked for writing, if there is one. */
  public static Optional<StaffInvitation> lockedByAddress(long tenant, String email) {
    return find("tenantId = ?1 and email = ?2", tenant, email)
        .withLock(PESSIMISTIC_WRITE)
        .firstResultOptional();
  }

  /** The invitation with this id, whatever business it is in, locked for writing, if it exists. */
  public static Optional<StaffInvitation> lockedById(long id) {
    return Optional.ofNullable(findById(id, PESSIMISTIC_WRITE));
  }

  /** How many invitations the business holds, expired ones included. */
  public static long countIn(long tenant) {
    return count("tenantId", tenant);
  }
}
