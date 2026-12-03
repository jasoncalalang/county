package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.time.Instant;

/** A user with access to a business they do not own. A row exists exactly while they have it. */
@Entity
@Table(name = "staff_member")
public class StaffMember extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "user_id")
  public long userId;

  @Column(name = "invited_by_user_id")
  public long invitedByUserId;

  @Column(name = "joined_at")
  public Instant joinedAt;

  /** The id of the business a user is staff of, or null. It selects the id only. */
  public static Long tenantIdOf(long userId) {
    return getEntityManager()
        .createQuery("select s.tenantId from StaffMember s where s.userId = :user", Long.class)
        .setParameter("user", userId)
        .getResultStream()
        .findFirst()
        .orElse(null);
  }

  /** How many staff the business has. */
  public static long countIn(long tenant) {
    return count("tenantId", tenant);
  }
}
