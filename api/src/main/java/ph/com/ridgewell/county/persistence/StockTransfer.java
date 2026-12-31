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
 * Goods taken from one branch to another in one step (ADR 0024, Decision 6): who moved them, and
 * when. What was moved is its movements. Never updated or deleted, which the database also refuses;
 * a slip is put right by a transfer back.
 */
@Entity
@Immutable
@Table(name = "stock_transfer")
public class StockTransfer extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "from_branch_id")
  public long fromBranchId;

  @Column(name = "to_branch_id")
  public long toBranchId;

  /** Empty for none. */
  public String note = "";

  @Column(name = "actor_user_id")
  public long actorUserId;

  public Instant at;

  @Column(name = "idempotency_key")
  public UUID idempotencyKey;

  /** The other of its two branches. */
  long otherThan(long branchId) {
    return branchId == fromBranchId ? toBranchId : fromBranchId;
  }
}
