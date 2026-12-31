package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/**
 * One change of a variant's stock: who, when, why, and what it left. Never updated or deleted,
 * which the database also refuses; a mistake is put right by another movement.
 */
@Entity
@Immutable
@Table(name = "stock_movement")
public class StockMovement extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "variant_id")
  public long variantId;

  /** The branch of the level it changed. */
  @Column(name = "branch_id")
  public long branchId;

  public BigDecimal change;

  @Column(name = "on_hand_after")
  public BigDecimal onHandAfter;

  public String reason;
  public String note;

  /** The order a delivery was of, and null for any other reason. */
  @Column(name = "order_id")
  public Long orderId;

  /** The lot it was of, and null for the goods in none. */
  @Column(name = "lot_id")
  public Long lotId;

  /** The run that made it or used it, and null for any other reason. */
  @Column(name = "production_run_id")
  public Long productionRunId;

  /** The receipt of a purchase order it came by, and null for what was received by hand. */
  @Column(name = "purchase_receipt_id")
  public Long purchaseReceiptId;

  /** The transfer it went or came by; null for any other reason. */
  @Column(name = "transfer_id")
  public Long transferId;

  @Column(name = "actor_user_id")
  public long actorUserId;

  public Instant at;

  /** The key a person's request carried, or null for a movement the system made. */
  @Column(name = "idempotency_key")
  public UUID idempotencyKey;

  /** What this left in its lot; {@link #onHandAfter} is what it left of the variant. */
  BigDecimal lotAfter() {
    return getEntityManager()
        .createQuery(
            "select sum(m.change) from StockMovement m"
                + " where m.tenantId = :tenant and :lot = m.lotId and m.id <= :movement",
            BigDecimal.class)
        .setParameter("tenant", tenantId)
        .setParameter("lot", lotId)
        .setParameter("movement", id)
        .getSingleResult();
  }

  /** Whether any variant of the product was ever moved, that is, whether it was ever tracked. */
  static boolean ofProduct(long tenantId, long productId) {
    return count(
            "tenantId = ?1 and variantId in (select v.id from ProductVariant v"
                + " where v.tenantId = ?1 and v.productId = ?2)",
            tenantId,
            productId)
        > 0;
  }
}
