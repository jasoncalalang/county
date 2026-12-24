package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.math.BigDecimal;

/** A line with the product's name, unit and price copied at placement. */
@Entity
@Table(name = "order_line")
public class OrderLine extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "order_id")
  public long orderId;

  @Column(name = "product_id")
  public long productId;

  @Column(name = "selling_unit_id")
  public long sellingUnitId;

  @Column(name = "product_name")
  public String productName;

  @Column(name = "unit_name")
  public String unitName;

  /** The variant's label as it was then, empty for none. */
  @Column(name = "variant_label")
  public String variantLabel;

  /** Whether the line's unit took fractions: its quantities are judged by this alone. */
  public boolean fractional;

  /** How many of the product's base unit one of the line's unit contained. */
  public int contains;

  @Column(name = "base_unit_name")
  public String baseUnitName;

  public BigDecimal quantity;

  /** The quantity in the product's base unit, which the database computes. */
  @Column(name = "base_quantity", insertable = false, updatable = false)
  public BigDecimal baseQuantity;

  public BigDecimal price;
  public BigDecimal total;
}
