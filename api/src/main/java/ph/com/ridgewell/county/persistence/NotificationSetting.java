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
        .createQuery(
            "select s.userId from NotificationSetting s where s.tenantId = :tenant and s.email"
                + " order by s.userId",
            Long.class)
        .setParameter("tenant", tenantId)
        .getResultList();
  }
}
