package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.time.LocalTime;

/**
 * A weekday's own cut-off (plan PI7): it replaces its branch's cut-off for orders placed on that
 * weekday, 1 Monday to 7 Sunday. One row per weekday in a branch.
 */
@Entity
@Table(name = "cutoff_override")
public class CutoffOverride extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "branch_id")
  public long branchId;

  @Column(name = "day_of_week")
  public int dayOfWeek;

  public LocalTime cutoff;
}
