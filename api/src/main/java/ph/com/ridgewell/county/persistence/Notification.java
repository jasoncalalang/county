package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.Immutable;

/** That the other side did something members are told of (ADR 0028). {@link Notices} writes it, once. */
@Entity
@Immutable
@Table(name = "notification")
public class Notification extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  /** The branch of the order; of a declined quote, the one its reseller was at. */
  @Column(name = "branch_id")
  public long branchId;

  @Column(name = "reseller_id")
  public long resellerId;

  /** One of {@code NotificationRules.Kind}, as it is stored. */
  public String kind;

  /** Null for a declined quote. */
  @Column(name = "order_id")
  public Long orderId;

  /** Null but for an answer to a quote. */
  @Column(name = "quote_id")
  public Long quoteId;

  public Instant at;
}
