package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/** Up to where a member has read what they are told of (ADR 0028). No row is nothing read. */
@Entity
@Immutable
@Table(name = "notification_read")
@IdClass(MemberKey.class)
public class NotificationRead extends PanacheEntityBase {
  @Id
  @Column(name = "tenant_id")
  public long tenantId;

  @Id
  @Column(name = "user_id")
  public long userId;

  @Column(name = "read_to")
  public long readTo;
}
