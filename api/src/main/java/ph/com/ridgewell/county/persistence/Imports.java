package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.ImportKind;
import ph.com.ridgewell.county.domain.PhilippineMobile;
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
  @Inject Branches branches;
  @Inject Catalog catalog;
  @Inject Clock clock;
  @Inject Resellers resellers;
  @Inject Tenants tenants;
  @Inject Units units;

  /** What an import created, now or, for a replay, when its key was first used. */
  public record Import(boolean replay, Results.ImportSummary summary) {}

  /** Creates a product for each row, or names every refused row and creates none. */
  @Transactional
  public Import products(String subject, List<Requests.Product> rows, UUID idempotencyKey) {
    var caller = tenants.caller(subject);
    var known = known(caller, ImportKind.PRODUCTS, idempotencyKey);
    if (known.isPresent()) return known.get();
    checkProducts(caller.tenantId(), rows);
    Instant at = Times.now(clock);
    rows.forEach(row -> catalog.add(caller, at, row));
    return finish(caller, at, ImportKind.PRODUCTS, rows.size(), idempotencyKey);
  }

  /** Creates a reseller for each row at one branch, each with its own link, or names every refused row. */
  @Transactional
  public Import resellers(
      String subject, Requests.NamedBranch at, List<Requests.Reseller> rows, UUID idempotencyKey) {
    var caller = tenants.caller(subject);
    var known = known(caller, ImportKind.RESELLERS, idempotencyKey);
    if (known.isPresent()) return known.get();
    var branch = branches.joined(caller.tenantId(), at);
    var mobiles = numbers(caller.tenantId(), rows);
    Instant now = Times.now(clock);
    for (int i = 0; i < rows.size(); i++)
      resellers.add(caller, branch, now, rows.get(i).name(), mobiles.get(i));
    return finish(caller, now, ImportKind.RESELLERS, rows.size(), idempotencyKey);
  }

  /**
   * Locks the business, then answers again what this key already created, if it did. A key spent on
   * the other kind must not show what it created.
   */
  private Optional<Import> known(Caller caller, ImportKind kind, UUID key) {
    tenants.locked(caller);
    var batch = ImportBatch.byKey(caller.tenantId(), key);
    if (batch.isPresent() && !batch.get().kind.equals(kind.wire()))
      throw Refusal.conflict("Idempotency key already used");
    return batch.map(b -> new Import(true, new Results.ImportSummary(b.createdCount)));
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
   * Refuses the file with one message for each row the rules refuse, the first that applies, by the
   * path of its field. Java compares the names within the file, to say which row repeats one; the
   * index on active names decides the rest, so a pair only the database sees as equal is its 409.
   * Java's comparison is slightly wider than the index: it also refuses a few pairs the database
   * accepts, such as two names that differ only by a long s for an s or a final sigma for a sigma.
   */
  private void checkProducts(long tenant, List<Requests.Product> rows) {
    Map<String, String> errors = new HashMap<>();
    Set<String> activeNames = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    for (int i = 0; i < rows.size(); i++) {
      String path = "rows[" + i + "].";
      var row = rows.get(i);
      String name = row.name().trim();
      boolean active = row.active() == null || row.active();
      boolean repeated = active && !activeNames.add(name);
      var unit = units.find(tenant, row.unitId());
      // A row with no minimum gets none, which every unit allows.
      Optional<String> minimum =
          row.minOrderQuantity() == null
              ? Optional.empty()
              : unit.flatMap(u -> Catalog.minimumRefusal(u, row.minOrderQuantity()));
      if (unit.isEmpty()) errors.put(path + "unitId", "Choose one of your units");
      else if (!unit.get().active) errors.put(path + "unitId", Units.RETIRED);
      else if (minimum.isPresent()) errors.put(path + "minOrderQuantity", minimum.get());
      else if (repeated) errors.put(path + "name", "This name is in the file more than once");
      else if (active && Product.activeNamed(tenant, name))
        errors.put(path + "name", "An active product already has this name");
    }
    if (!errors.isEmpty()) throw Refusal.fields(errors);
  }

  /** Each row's mobile number in the stored form, or one message for each row the rules refuse. */
  private static List<String> numbers(long tenant, List<Requests.Reseller> rows) {
    Map<String, String> errors = new HashMap<>();
    List<String> mobiles = new ArrayList<>();
    for (int i = 0; i < rows.size(); i++) {
      String field = "rows[" + i + "].mobile";
      try {
        String mobile = PhilippineMobile.normalize(rows.get(i).mobile());
        if (mobiles.contains(mobile))
          errors.put(field, "This number is in the file more than once");
        else if (Reseller.mobileTaken(tenant, mobile))
          errors.put(field, "Another reseller already has this number");
        mobiles.add(mobile);
      } catch (IllegalArgumentException e) {
        errors.put(field, e.getMessage());
      }
    }
    if (!errors.isEmpty()) throw Refusal.fields(errors);
    return mobiles;
  }
}
