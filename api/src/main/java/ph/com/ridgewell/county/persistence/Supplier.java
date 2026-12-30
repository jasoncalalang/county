package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;

/**
 * Who the business buys from. A name and contact details, which only the owner sees and which are
 * never logged. Guarded by the lock of its business.
 */
@Entity
@Table(name = "supplier")
public class Supplier extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  public String name;

  @Column(name = "contact_name")
  public String contactName = "";

  /** As {@code +639171234567}; null for none. */
  public String mobile;

  /** Null for none. */
  public String email;

  public String address = "";
  public String note = "";
  public boolean active = true;
}
