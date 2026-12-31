package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.math.BigDecimal;

/**
 * How much of a variant there is, in its product's base unit (ADR 0023). Every variant has one row,
 * tracked or not, which a trigger writes with the variant. It is a lock target: the last of any
 * transaction, several by ascending id (api/README.md).
 */
@Entity
@Table(name = "stock_level")
public class StockLevel extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "variant_id")
  public long variantId;

  /** Where these goods are (ADR 0024). */
  @Column(name = "branch_id")
  public long branchId;

  /** Less than nothing after a delivery of more than was counted. */
  @Column(name = "on_hand")
  public BigDecimal onHand;

  /** Where to order again, or null for no point. */
  @Column(name = "reorder_point")
  public BigDecimal reorderPoint;
}
