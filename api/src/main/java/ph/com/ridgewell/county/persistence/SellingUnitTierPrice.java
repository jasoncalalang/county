package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.math.BigDecimal;

/** One selling unit's price under one tier. Guarded by the lock of the selling unit's product. */
@Entity
@Table(name = "selling_unit_tier_price")
public class SellingUnitTierPrice extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "selling_unit_id")
  public long sellingUnitId;

  @Column(name = "price_tier_id")
  public long priceTierId;

  public BigDecimal price;
}
