package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import ph.com.ridgewell.county.domain.PurchaseRules;

/**
 * What the business orders of a supplier (ADR 0016). A draft is edited whole; once ordered only its
 * status changes. Guarded by the lock of its own row, a lock target of ADR 0015.
 */
@Entity
@Table(name = "purchase_order")
public class PurchaseOrder extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  /** Where its goods come in, from the day it was written; every receipt follows it. */
  @Column(name = "branch_id")
  public long branchId;

  public long number;

  @Column(name = "supplier_id")
  public long supplierId;

  /** What the supplier was called when it was ordered; null for one that never was. */
  @Column(name = "supplier_name")
  public String supplierName;

  public String status = PurchaseRules.Status.DRAFT.wire();

  @Column(name = "expected_on")
  public LocalDate expectedOn;

  public String note = "";
  public BigDecimal total;

  @Column(name = "created_by_user_id")
  public long createdByUserId;

  @Column(name = "created_at")
  public Instant createdAt;

  @Column(name = "ordered_by_user_id")
  public Long orderedByUserId;

  @Column(name = "ordered_at")
  public Instant orderedAt;

  /** Who closed it or cancelled it. */
  @Column(name = "closed_by_user_id")
  public Long closedByUserId;

  @Column(name = "closed_at")
  public Instant closedAt;

  @Column(name = "idempotency_key")
  public UUID idempotencyKey;

  /** One more at each edit of the draft. */
  public int revision = 1;

  static Optional<PurchaseOrder> inTenant(long tenant, long id, LockModeType lock) {
    return find("tenantId = ?1 and id = ?2", tenant, id).withLock(lock).singleResultOptional();
  }
}
