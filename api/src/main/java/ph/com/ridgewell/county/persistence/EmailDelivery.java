package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import ph.com.ridgewell.county.domain.NotificationRules;
import ph.com.ridgewell.county.domain.NotificationRules.EmailState;

/** One email to one member of one thing that happened (ADR 0028). It has no address and no words. */
@Entity
@Table(name = "email_delivery")
public class EmailDelivery extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "notification_id")
  public long notificationId;

  @Column(name = "user_id")
  public long userId;

  /** One of {@link EmailState}, as it is stored. */
  public String state;

  /** How often it was tried and did not go. */
  public int tries;

  @Column(name = "not_before")
  public Instant notBefore;

  /** When the sending that is under way, or was the last, began. */
  @Column(name = "claimed_at")
  public Instant claimedAt;

  @Column(name = "closed_at")
  public Instant closedAt;

  /** One that is to go from this moment on. */
  static EmailDelivery of(Notification notification, long userId, Instant now) {
    var delivery = new EmailDelivery();
    delivery.tenantId = notification.tenantId;
    delivery.notificationId = notification.id;
    delivery.userId = userId;
    delivery.state = EmailState.PENDING.wire();
    delivery.notBefore = now;
    return delivery;
  }

  void begin(Instant now) {
    state = EmailState.SENDING.wire();
    claimedAt = now;
  }

  /** It did not go, and is tried again after a while. */
  void putOff(Instant now) {
    state = EmailState.PENDING.wire();
    tries++;
    notBefore = now.plus(NotificationRules.retryAfter(tries));
  }

  void close(EmailState as, Instant now) {
    state = as.wire();
    closedAt = now;
  }
}
