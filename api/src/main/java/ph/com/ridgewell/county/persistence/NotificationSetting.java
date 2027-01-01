package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import org.hibernate.annotations.Immutable;

/** What a member wants of what they are told of (ADR 0028). No row is no email. */
@Entity
@Immutable
@Table(name = "notification_setting")
@IdClass(NotificationSetting.Key.class)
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

  public static class Key implements Serializable {
    public long tenantId;
    public long userId;

    @Override
    public boolean equals(Object o) {
      return o instanceof Key k && tenantId == k.tenantId && userId == k.userId;
    }

    @Override
    public int hashCode() {
      return Objects.hash(tenantId, userId);
    }
  }
}
