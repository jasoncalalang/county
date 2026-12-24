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

  @Column(name = "product_name")
  public String productName;

  /** The code the release before units reads; only written and copied. */
  public String unit;

  @Column(name = "unit_name")
  public String unitName;

  /** Whether the line's unit took fractions: its quantities are judged by this alone. */
  public boolean fractional;

  public BigDecimal quantity;
  public BigDecimal price;
  public BigDecimal total;
}
