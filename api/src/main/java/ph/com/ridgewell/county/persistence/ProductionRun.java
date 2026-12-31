package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/**
 * How much of a variant was made, by whom and when (plan PI13), under the names of that moment.
 * Never updated or deleted, which the database also refuses. After a mistake a count puts the stock
 * right, and nothing what the day says was made for it.
 */
@Entity
@Immutable
@Table(name = "production_run")
public class ProductionRun extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  /** Where it was made, of what was there. */
  @Column(name = "branch_id")
  public long branchId;

  @Column(name = "variant_id")
  public long variantId;

  @Column(name = "product_name")
  public String productName;

  @Column(name = "variant_label")
  public String variantLabel;

  @Column(name = "unit_name")
  public String unitName;

  public BigDecimal produced;

  /** What a batch of the recipe made then, or null for a variant that had none. */
  public BigDecimal yield;

  /** As it was typed, empty for none: a later correction of the lot does not reach it. */
  @Column(name = "lot_code")
  public String lotCode = "";

  @Column(name = "expires_on")
  public LocalDate expiresOn;

  /** The delivery date it was made for, or null for none in particular. */
  @Column(name = "for_date")
  public LocalDate forDate;

  @Column(name = "actor_user_id")
  public long actorUserId;

  public Instant at;

  @Column(name = "idempotency_key")
  public UUID idempotencyKey;
}
