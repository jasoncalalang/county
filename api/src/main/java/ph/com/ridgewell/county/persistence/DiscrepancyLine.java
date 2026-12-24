package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.math.BigDecimal;

/** One line of a report, with the order line's name, unit, quantity and price copied. */
@Entity
@Table(name = "discrepancy_line")
public class DiscrepancyLine extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "report_id")
  public long reportId;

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

  @Column(name = "ordered_quantity")
  public BigDecimal orderedQuantity;

  @Column(name = "received_quantity")
  public BigDecimal receivedQuantity;

  public BigDecimal price;

  @Column(name = "shortfall_total")
  public BigDecimal shortfallTotal;
}
