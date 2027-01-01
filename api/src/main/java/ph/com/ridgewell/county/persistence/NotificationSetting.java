package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import org.hibernate.annotations.Immutable;

/** What a member wants of what they are told of (ADR 0028). No row is no email. */
@Entity
@Immutable
@Table(name = "notification_setting")
@IdClass(MemberKey.class)
public class NotificationSetting extends PanacheEntityBase {
  /**
   * Whom a business sends email to: its owner and its staff as they are now, each if they said so
   * since they last joined. Who was removed and joined again says so again.
   */
  private static final String WANTED =
      """
      select s.userId from NotificationSetting s
      where s.tenantId = :tenant and s.email
        and (exists (select b.id from Business b where b.id = s.tenantId and b.ownerUserId = s.userId)
          or exists (select m.id from StaffMember m
            where m.tenantId = s.tenantId and m.userId = s.userId and m.joinedAt <= s.changedAt))
      """;

  @Id
  @Column(name = "tenant_id")
  public long tenantId;

  @Id
  @Column(name = "user_id")
  public long userId;

  public boolean email;

  /** When the member last said so. */
  @Column(name = "changed_at")
  public Instant changedAt;

  /** The users a business sends email to. */
  static List<Long> wantEmail(long tenantId) {
    return getEntityManager()
        .createQuery(WANTED + " order by s.userId", Long.class)
        .setParameter("tenant", tenantId)
        .getResultList();
  }

  /** Whether a business sends email to this user. */
  static boolean wantsEmail(long tenantId, long userId) {
    return !getEntityManager()
        .createQuery(WANTED + " and s.userId = :user", Long.class)
        .setParameter("tenant", tenantId)
        .setParameter("user", userId)
        .getResultList()
        .isEmpty();
  }
}
