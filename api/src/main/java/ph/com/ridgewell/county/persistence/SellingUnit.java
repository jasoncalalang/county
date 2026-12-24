package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.math.BigDecimal;

/**
 * A unit a product is sold by, at a price of its own: the base unit, which contains 1, or a bigger
 * one, which contains a whole number of it. What it contains never changes. Guarded by its product's
 * lock, as its tier prices are.
 */
@Entity
@Table(name = "selling_unit")
public class SellingUnit extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "variant_id")
  public long variantId;

  @Column(name = "unit_id")
  public long unitId;

  public int contains;
  public BigDecimal price;
  public boolean active = true;
}
