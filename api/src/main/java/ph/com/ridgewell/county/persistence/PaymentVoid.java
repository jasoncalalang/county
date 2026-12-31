package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.Immutable;

/** That a payment was recorded by mistake, and why. Once for a payment, never updated or deleted. */
@Entity
@Immutable
@Table(name = "payment_void")
public class PaymentVoid extends PanacheEntityBase {
  /** That a payment {@code p} stands, for a query over payments. */
  static final String NONE_OF =
      " and not exists (select v.paymentId from PaymentVoid v"
          + " where v.tenantId = p.tenantId and v.paymentId = p.id)";

  @Id
  @Column(name = "payment_id")
  public Long paymentId;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "reseller_id")
  public long resellerId;

  public String reason;

  @Column(name = "actor_user_id")
  public long actorUserId;

  public Instant at;

  /** Whether a payment of the tenant is voided. */
  static boolean isOf(long tenant, long payment) {
    return count("tenantId = ?1 and paymentId = ?2", tenant, payment) > 0;
  }
}
