package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;

/**
 * One field an audit log entry changed, as text: what it was and what it became, null for nothing.
 * Written only by the audit log's one writer; never updated or deleted.
 */
@Entity
@Immutable
@Table(name = "audit_change")
public class AuditChange extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "entry_id")
  public long entryId;

  public String field;

  @Column(name = "from_value")
  public String fromValue;

  @Column(name = "to_value")
  public String toValue;
}
