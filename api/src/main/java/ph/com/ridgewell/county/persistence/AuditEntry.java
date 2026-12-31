package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.time.Instant;
import org.hibernate.annotations.Immutable;

/**
 * Who changed what in a business, and when: one audit log entry. Written only by the audit log's
 * one writer; never updated or deleted, which the database also refuses.
 */
@Entity
@Immutable
@Table(name = "audit_entry")
public class AuditEntry extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  public Instant at;

  @Column(name = "actor_user_id")
  public long actorUserId;

  public String action;

  @Column(name = "product_id")
  public Long productId;

  @Column(name = "price_tier_id")
  public Long priceTierId;

  @Column(name = "reseller_id")
  public Long resellerId;

  @Column(name = "quote_id")
  public Long quoteId;

  @Column(name = "staff_user_id")
  public Long staffUserId;

  @Column(name = "invitation_id")
  public Long invitationId;

  @Column(name = "unit_id")
  public Long unitId;

  @Column(name = "selling_unit_id")
  public Long sellingUnitId;

  @Column(name = "variant_id")
  public Long variantId;

  @Column(name = "supplier_id")
  public Long supplierId;

  @Column(name = "purchase_order_id")
  public Long purchaseOrderId;

  @Column(name = "branch_id")
  public Long branchId;
}
