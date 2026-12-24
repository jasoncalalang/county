package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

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

  public static Optional<SellingUnitTierPrice> of(long tenant, long sellingUnitId, long tierId) {
    return find(
            "tenantId = ?1 and sellingUnitId = ?2 and priceTierId = ?3",
            tenant,
            sellingUnitId,
            tierId)
        .singleResultOptional();
  }

  /** The prices of a tier, by selling unit. */
  static Map<Long, BigDecimal> onTier(long tenant, long tierId) {
    Map<Long, BigDecimal> prices = new HashMap<>();
    for (SellingUnitTierPrice p :
        SellingUnitTierPrice.<SellingUnitTierPrice>list(
            "tenantId = ?1 and priceTierId = ?2", tenant, tierId))
      prices.put(p.sellingUnitId, p.price);
    return prices;
  }
}
