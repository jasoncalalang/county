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
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/** So much of a payment for an order of the reseller who paid. Never updated or deleted. */
@Entity
@Immutable
@Table(name = "payment_allocation")
public class PaymentAllocation extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "reseller_id")
  public long resellerId;

  @Column(name = "payment_id")
  public long paymentId;

  @Column(name = "order_id")
  public long orderId;

  public BigDecimal amount;

  @Column(name = "actor_user_id")
  public long actorUserId;

  public Instant at;

  /** The use of credit that wrote it, or null for a line written with its payment. */
  @Column(name = "credit_key")
  public UUID creditKey;
}
