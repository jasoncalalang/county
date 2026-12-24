package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.ImportKind;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;

/**
 * The owner's file imports (plan PI8). An import is one transaction: every row is created as a
 * single create would create it, with the same audit entry, or none is.
 *
 * <p>It locks the business for writing before it reads anything of it, and nothing else (ADR 0013):
 * it waits for a placement that holds the row, and two imports of one business run one after the
 * other. The key is looked up under that lock and before any rule, or the retry of a finished
 * import would be refused as duplicates of its own rows. The rows it inserts are not lock targets
 * (ADR 0015).
 */
@ApplicationScoped
public class Imports {
  @Inject Catalog catalog;
  @Inject Clock clock;
  @Inject Resellers resellers;
  @Inject Tenants tenants;

  /** What an import created, now or, for a replay, when its key was first used. */
  public record Import(boolean replay, Results.ImportSummary summary) {}

  /** Creates a product for each row, or names every refused row and creates none. */
  @Transactional
  public Import products(String subject, List<Requests.Product> rows, UUID idempotencyKey) {
    var caller = tenants.caller(subject);
    tenants.locked(caller);
    var known = ImportBatch.byKey(caller.tenantId(), idempotencyKey);
    if (known.isPresent()) return replay(known.get(), ImportKind.PRODUCTS);
    var errors = refusedProducts(caller.tenantId(), rows);
    if (!errors.isEmpty()) throw Refusal.fields(errors);
    Instant at = Times.now(clock);
    rows.forEach(row -> catalog.add(caller, at, row));
    return finish(caller, at, ImportKind.PRODUCTS, rows.size(), idempotencyKey);
  }

  /** Creates a reseller for each row, each with its own link, or names every refused row. */
  @Transactional
  public Import resellers(String subject, List<Requests.Reseller> rows, UUID idempotencyKey) {
    var caller = tenants.caller(subject);
    tenants.locked(caller);
    var known = ImportBatch.byKey(caller.tenantId(), idempotencyKey);
    if (known.isPresent()) return replay(known.get(), ImportKind.RESELLERS);
    Map<String, String> errors = new HashMap<>();
    for (int i = 0; i < rows.size(); i++) {
      String path = "rows[" + i + "].";
      try {
        resellers.create(subject, rows.get(i).name(), rows.get(i).mobile());
      } catch (Refusal refusal) {
        if (refusal.kind() != Refusal.Kind.INVALID) throw refusal;
        refusal.errors().forEach((field, message) -> errors.put(path + field, message));
      }
    }
    if (!errors.isEmpty()) throw Refusal.fields(errors);
    return finish(caller, Times.now(clock), ImportKind.RESELLERS, rows.size(), idempotencyKey);
  }

  /** The first answer again. A key spent on the other kind must not show what it created. */
  private static Import replay(ImportBatch known, ImportKind kind) {
    if (!known.kind.equals(kind.wire())) throw Refusal.conflict("Idempotency key already used");
    return new Import(true, new Results.ImportSummary(known.createdCount));
  }

  /** Keeps the key, so that a retry is answered instead of creating the rows again. */
  private static Import finish(Caller caller, Instant at, ImportKind kind, int created, UUID key) {
    var batch = new ImportBatch();
    batch.tenantId = caller.tenantId();
    batch.kind = kind.wire();
    batch.idempotencyKey = key;
    batch.createdCount = created;
    batch.createdByUserId = caller.userId();
    batch.createdAt = at;
    batch.persist();
    ImportBatch.flush();
    return new Import(false, new Results.ImportSummary(created));
  }

  /**
   * One message for each row the rules refuse, the first that applies, by the path of its field. The
   * comparison of names in the file only makes the message specific: the index on active names
   * decides, so a pair only the database sees as equal is its 409.
   */
  private static Map<String, String> refusedProducts(long tenant, List<Requests.Product> rows) {
    Map<String, String> errors = new HashMap<>();
    Set<String> activeNames = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    for (int i = 0; i < rows.size(); i++) {
      String path = "rows[" + i + "].";
      var row = rows.get(i);
      String name = row.name().trim();
      boolean active = row.active() == null || row.active();
      boolean repeated = active && !activeNames.add(name);
      // A row with no minimum gets none, which every unit allows.
      Optional<String> minimum =
          row.minOrderQuantity() == null
              ? Optional.empty()
              : Catalog.minimumRefusal(row.unit(), row.minOrderQuantity());
      if (minimum.isPresent()) errors.put(path + "minOrderQuantity", minimum.get());
      else if (repeated) errors.put(path + "name", "This name is in the file more than once");
      else if (active && Product.activeNamed(tenant, name))
        errors.put(path + "name", "An active product already has this name");
    }
    return errors;
  }
}
