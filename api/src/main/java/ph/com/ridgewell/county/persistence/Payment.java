package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import ph.com.ridgewell.county.domain.PaymentRules;

/**
 * Money that came from a reseller (ADR 0026): who recorded it, and when. Never updated or deleted,
 * which the database also refuses; a mistake is voided and recorded again.
 */
@Entity
@Immutable
@Table(name = "payment")
public class Payment extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "reseller_id")
  public long resellerId;

  public BigDecimal amount;

  /** One of {@link PaymentRules.Method}, as it is stored. */
  public String method;

  /** Empty for none. */
  public String reference = "";

  /** Empty for none. */
  public String note = "";

  /** The day the money came, in Manila. */
  @Column(name = "paid_on")
  public LocalDate paidOn;

  @Column(name = "actor_user_id")
  public long actorUserId;

  public Instant at;

  @Column(name = "idempotency_key")
  public UUID idempotencyKey;

  /** Whose payment it is, or empty for none of the tenant's: read before its reseller is held. */
  static Optional<Long> resellerOf(long tenant, long id) {
    return getEntityManager()
        .createQuery(
            "select p.resellerId from Payment p where p.tenantId = :tenant and p.id = :id",
            Long.class)
        .setParameter("tenant", tenant)
        .setParameter("id", id)
        .getResultStream()
        .findFirst();
  }
}
