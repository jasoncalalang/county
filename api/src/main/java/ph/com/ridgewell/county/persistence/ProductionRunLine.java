package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import org.hibernate.annotations.Immutable;

/** What the recipe asked for of an ingredient of a run, and what was used, in its own base unit. */
@Entity
@Immutable
@Table(name = "production_run_line")
public class ProductionRunLine extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "run_id")
  public long runId;

  @Column(name = "ingredient_variant_id")
  public long ingredientVariantId;

  @Column(name = "product_name")
  public String productName;

  @Column(name = "variant_label")
  public String variantLabel;

  @Column(name = "unit_name")
  public String unitName;

  public BigDecimal planned;
  public BigDecimal used;
}
