package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/**
 * Goods that came for a purchase order: who received them, and when. Never updated or deleted,
 * which the database also refuses. A count puts the stock right after a mistake, and what the
 * purchase order says was received stays as it was entered.
 */
@Entity
@Immutable
@Table(name = "purchase_receipt")
public class PurchaseReceipt extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "po_id")
  public long poId;

  /** The number of the supplier's own delivery receipt, empty for none. */
  public String reference = "";

  @Column(name = "actor_user_id")
  public long actorUserId;

  public Instant at;

  @Column(name = "idempotency_key")
  public UUID idempotencyKey;
}
