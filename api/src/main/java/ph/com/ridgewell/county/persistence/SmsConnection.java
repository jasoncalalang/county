package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Optional;

/**
 * The Semaphore account a business connected (ADR 0028), or one before it: a business has one that
 * is not ended. Its key is sealed by {@link SecretBox}.
 */
@Entity
@Table(name = "sms_connection")
public class SmsConnection extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  /** What the key is sealed for, with the business: random, and of one connection. */
  public String ref;

  /** Null once the connection ended: the key is erased then. */
  @Column(name = "key_sealed")
  public String keySealed;

  /** Null for the sender name the account has by itself. */
  @Column(name = "sender_name")
  public String senderName;

  @Column(name = "connected_at")
  public Instant connectedAt;

  @Column(name = "ended_at")
  public Instant endedAt;

  /** The connection of this business that is not ended. */
  static Optional<SmsConnection> current(long tenantId) {
    return find("tenantId = ?1 AND endedAt IS NULL", tenantId).firstResultOptional();
  }

  /** Where the key belongs. */
  SecretBox.Place place() {
    return new SecretBox.Place(tenantId, ref, SecretBox.Purpose.SMS);
  }
}
