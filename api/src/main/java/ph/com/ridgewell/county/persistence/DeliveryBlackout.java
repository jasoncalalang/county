package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.time.LocalDate;

/**
 * A date on which a branch delivers nothing (plan PI7), with the owner's optional note. One row per
 * date in a branch; the note is the owner's and never reaches a reseller.
 */
@Entity
@Table(name = "delivery_blackout")
public class DeliveryBlackout extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "branch_id")
  public long branchId;

  @Column(name = "blackout_date")
  public LocalDate blackoutDate;

  public String label = "";
}
