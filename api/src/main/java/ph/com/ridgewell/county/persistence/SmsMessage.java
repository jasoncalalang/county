package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import ph.com.ridgewell.county.domain.SmsRules;

/** One text to a reseller of one order (ADR 0028). It has no number and no words. */
@Entity
@Table(name = "sms_message")
public class SmsMessage extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "reseller_id")
  public long resellerId;

  @Column(name = "order_id")
  public long orderId;

  /** One of {@link SmsRules.Kind}, as it is stored. */
  public String kind;

  /** One of {@link SmsRules.State}, as it is stored. */
  public String state;

  /** One of {@link SmsRules.Reason}, as it is stored: null unless it was skipped. */
  public String reason;

  /** When the order was confirmed or cancelled. */
  public Instant at;

  @Column(name = "not_before")
  public Instant notBefore;

  /** When a round took it, to send or to close it: that was a turn of its business, and comes once. */
  @Column(name = "claimed_at")
  public Instant claimedAt;

  /** What Semaphore calls it, once it was sent. */
  @Column(name = "provider_ref")
  public String providerRef;

  /** One of this order that waits, until the hours in which a text goes. */
  static SmsMessage of(SalesOrder order, SmsRules.Kind kind, Instant at) {
    var message = new SmsMessage();
    message.tenantId = order.tenantId;
    message.resellerId = order.resellerId;
    message.orderId = order.id;
    message.kind = kind.wire();
    message.state = SmsRules.State.PENDING.wire();
    message.at = at;
    message.notBefore = SmsRules.dueAt(at);
    return message;
  }

  /** It is not to go any more, for this. */
  void skip(SmsRules.Reason why, Instant now) {
    state = SmsRules.State.SKIPPED.wire();
    claimedAt = now;
    reason = why.wire();
  }

  void begin(Instant now) {
    state = SmsRules.State.SENDING.wire();
    claimedAt = now;
  }

  void end(SmsRules.State as, String ref) {
    state = as.wire();
    providerRef = ref;
  }
}
