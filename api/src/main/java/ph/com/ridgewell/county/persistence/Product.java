package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.Optional;

@Entity
@Table(name = "product")
public class Product extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  public String name;

  /** The code the release before units reads; only written ({@code UnitRules.legacyCode}). */
  public String unit;

  @Column(name = "unit_id")
  public Long unitId;

  public BigDecimal price;
  public boolean active = true;
  @Column(name = "min_order_quantity")
  public BigDecimal minOrderQuantity = BigDecimal.ZERO;

  public static Optional<Product> inTenant(long tenant, long id, LockModeType lock) {
    return find("tenantId = ?1 and id = ?2", tenant, id).withLock(lock).singleResultOptional();
  }

  /** Whether an active product of the tenant has this name in any case, as its index compares. */
  public static boolean activeNamed(long tenant, String name) {
    return count("tenantId = ?1 and active = true and lower(name) = lower(?2)", tenant, name) > 0;
  }
}
