package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.math.BigDecimal;
import org.hibernate.annotations.Generated;

/**
 * What is bought of one variant, as it was called when the draft was last saved. {@link
 * LineCapture} writes it.
 */
@Entity
@Table(name = "purchase_order_line")
public class PurchaseOrderLine extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "po_id")
  public long poId;

  @Column(name = "variant_id")
  public long variantId;

  @Column(name = "product_name")
  public String productName;

  @Column(name = "variant_label")
  public String variantLabel;

  /** The unit it is bought in, which need not be one the variant is sold by. */
  @Column(name = "unit_id")
  public long unitId;

  @Column(name = "unit_name")
  public String unitName;

  public boolean fractional;

  /** How much of the product's base unit one of that unit contains. */
  public int contains;

  @Column(name = "base_unit_name")
  public String baseUnitName;

  public BigDecimal quantity;

  /** Of one of the unit it is bought in; 0 for goods given free. */
  public BigDecimal cost;

  public BigDecimal total;

  /** The quantity in the product's base unit, which the database works out. */
  @Generated
  @Column(name = "base_quantity", insertable = false, updatable = false)
  public BigDecimal baseQuantity;

  /** Whether a variant of the product is on a purchase order, whatever became of that. */
  static boolean ofProduct(long tenantId, long productId) {
    return count(
            "tenantId = ?1 and variantId in (select v.id from ProductVariant v"
                + " where v.tenantId = ?1 and v.productId = ?2)",
            tenantId,
            productId)
        > 0;
  }
}
