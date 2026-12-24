package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/**
 * One finished file import: its key, its kind and how many rows it created. Inserted under the
 * business lock and never changed, so it is not a lock target (ADR 0015).
 */
@Entity
@Immutable
@Table(name = "import_batch")
public class ImportBatch extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  public String kind;

  @Column(name = "idempotency_key")
  public UUID idempotencyKey;

  @Column(name = "created_count")
  public int createdCount;

  @Column(name = "created_by_user_id")
  public long createdByUserId;

  @Column(name = "created_at")
  public Instant createdAt;

  public static Optional<ImportBatch> byKey(long tenant, UUID key) {
    return find("tenantId = ?1 and idempotencyKey = ?2", tenant, key).singleResultOptional();
  }
}
