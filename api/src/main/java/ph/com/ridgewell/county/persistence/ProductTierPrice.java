package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.Optional;

/**
 * One product's price under one tier, for the release before selling units: the same as its base
 * unit's in {@link SellingUnitTierPrice}, and written after it.
 */
@Entity
@Table(name = "product_tier_price")
public class ProductTierPrice extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "product_id")
  public long productId;

  @Column(name = "price_tier_id")
  public long priceTierId;

  public BigDecimal price;

  public static Optional<ProductTierPrice> of(long tenant, long productId, long tierId) {
    return find(
            "tenantId = ?1 and productId = ?2 and priceTierId = ?3", tenant, productId, tierId)
        .singleResultOptional();
  }

  /** Writes the row, whether or not there is one. */
  static void write(long tenant, long productId, long tierId, BigDecimal price) {
    var row = of(tenant, productId, tierId).orElseGet(ProductTierPrice::new);
    row.tenantId = tenant;
    row.productId = productId;
    row.priceTierId = tierId;
    row.price = price;
    row.persist();
    flush();
  }

  /** Deletes the row, if there is one. */
  static void remove(long tenant, long productId, long tierId) {
    delete("tenantId = ?1 and productId = ?2 and priceTierId = ?3", tenant, productId, tierId);
  }
}
