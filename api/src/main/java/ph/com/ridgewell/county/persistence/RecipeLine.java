package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;

/** How much of an ingredient a batch takes, in the ingredient's own base unit. */
@Entity
@Table(name = "recipe_line")
public class RecipeLine extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "recipe_id")
  public long recipeId;

  /** The variant the recipe is of, for the database to refuse one that is its own ingredient. */
  @Column(name = "made_variant_id")
  public long madeVariantId;

  @Column(name = "ingredient_variant_id")
  public long ingredientVariantId;

  public BigDecimal quantity;
}
