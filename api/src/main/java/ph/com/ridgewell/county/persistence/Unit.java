package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;

/**
 * One of a business's own units. Whether it takes fractions is set when it is made and never
 * changes, so that no quantity already stored can break the rule it was entered under.
 */
@Entity
@Table(name = "unit")
public class Unit extends PanacheEntityBase {
  /** The unit {@code u} of a product {@code p}, for a query over both. */
  static final String OF_PRODUCT =
      " join Unit u on u.tenantId = p.tenantId and u.id = p.unitId";

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  public String name;
  public boolean fractional;
  public boolean active = true;

  /** Which of the three units every business starts with this is; null for one it made. */
  public String code;
}
