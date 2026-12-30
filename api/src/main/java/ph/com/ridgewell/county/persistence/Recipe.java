package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;

/**
 * What a batch of a variant makes (plan PI13), in its product's base unit; its lines are what goes
 * in. A variant has one at most. Guarded by that product's lock, as its selling units are.
 */
@Entity
@Table(name = "recipe")
public class Recipe extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "variant_id")
  public long variantId;

  public BigDecimal yield;
}
