package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * The PayMongo account a business connected (ADR 0027), or one before it: a business has one that
 * is not ended. Its secrets are sealed by {@link SecretBox}.
 */
@Entity
@Table(name = "payment_connection")
public class PaymentConnection extends PanacheEntityBase {
  /** The secrets a PayMongo account has: one that is not here is not sealed again under a new key. */
  static final List<SecretBox.Purpose> SECRETS =
      List.of(SecretBox.Purpose.KEY, SecretBox.Purpose.WEBHOOK);

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  /** The random part of the address PayMongo calls: it says whose event one is. */
  public String hook;

  /** Whether the key is a live one: with a test key no money moves. */
  public boolean live;

  /** Null once the connection ended: the key is erased then. */
  @Column(name = "key_sealed")
  public String keySealed;

  /** What PayMongo signs its events with, kept when the connection ends. */
  @Column(name = "webhook_sealed")
  public String webhookSealed;

  /** What PayMongo calls the endpoint county registered. */
  @Column(name = "provider_webhook_id")
  public String providerWebhookId;

  @Column(name = "connected_at")
  public Instant connectedAt;

  @Column(name = "ended_at")
  public Instant endedAt;

  /** The connection of this business that is not ended. */
  static Optional<PaymentConnection> current(long tenantId) {
    return find("tenantId = ?1 AND endedAt IS NULL", tenantId).firstResultOptional();
  }

  /** The connection PayMongo sends its events to at this address, ended or not. */
  static Optional<PaymentConnection> byHook(String hook) {
    return find("hook", hook).singleResultOptional();
  }

  /** Every connection of this business, ended or not. */
  static List<PaymentConnection> all(long tenantId) {
    return list("tenantId", tenantId);
  }

  /** The sealed value for this purpose; null for the key of an ended connection, and for no value. */
  String sealed(SecretBox.Purpose purpose) {
    return switch (purpose) {
      case KEY -> keySealed;
      case WEBHOOK -> webhookSealed;
      default -> throw none(purpose);
    };
  }

  void sealed(SecretBox.Purpose purpose, String value) {
    switch (purpose) {
      case KEY -> keySealed = value;
      case WEBHOOK -> webhookSealed = value;
      default -> throw none(purpose);
    }
  }

  private static IllegalArgumentException none(SecretBox.Purpose purpose) {
    return new IllegalArgumentException("A PayMongo account has no secret for " + purpose);
  }

  /** Where that value belongs. */
  SecretBox.Place place(SecretBox.Purpose purpose) {
    return new SecretBox.Place(tenantId, hook, purpose);
  }
}
