package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import ph.com.ridgewell.county.domain.Refusal;

@Entity
@Table(name = "product")
public class Product extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  public String name;

  @Column(name = "unit_id")
  public Long unitId;

  public boolean active = true;

  @Column(name = "min_order_quantity")
  public BigDecimal minOrderQuantity = BigDecimal.ZERO;

  /** Whether its stock is counted (ADR 0023). */
  @Column(name = "stock_tracked")
  public boolean stockTracked;

  /** Whether goods in must name a lot (ADR 0025). */
  @Column(name = "lots_tracked")
  public boolean lotsTracked;

  public static Optional<Product> inTenant(long tenant, long id, LockModeType lock) {
    return find("tenantId = ?1 and id = ?2", tenant, id).withLock(lock).singleResultOptional();
  }

  /** The products with these ids, share-locked in ascending order: a stable order avoids deadlocks. */
  static Map<Long, Product> shared(long tenant, Collection<Long> ids) {
    Map<Long, Product> products = new HashMap<>();
    for (long id : new TreeSet<>(ids))
      products.put(
          id,
          inTenant(tenant, id, LockModeType.PESSIMISTIC_READ).orElseThrow(Refusal::notFound));
    return products;
  }

  /** The products of these variants of the business, by variant, share-locked in the same order. */
  static Map<Long, Product> sharedOf(long tenant, Collection<Long> variants) {
    Map<Long, Long> ids = new HashMap<>();
    for (long variant : variants)
      ids.put(variant, ProductVariant.productOf(tenant, variant).orElseThrow(Refusal::notFound));
    var products = shared(tenant, ids.values());
    Map<Long, Product> byVariant = new HashMap<>();
    ids.forEach((variant, product) -> byVariant.put(variant, products.get(product)));
    return byVariant;
  }

  /** Whether an active product of the tenant has this name in any case, as its index compares. */
  public static boolean activeNamed(long tenant, String name) {
    return count("tenantId = ?1 and active = true and lower(name) = lower(?2)", tenant, name) > 0;
  }
}
