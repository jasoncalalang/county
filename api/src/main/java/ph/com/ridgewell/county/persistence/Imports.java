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
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;

/**
 * The owner's file imports (plan PI8). An import is one transaction: every row is created as a
 * single create would create it, with the same audit entry, or none is.
 */
@ApplicationScoped
public class Imports {
  @Inject Catalog catalog;
  @Inject Clock clock;
  @Inject Tenants tenants;

  /** Creates a product for each row, or names every refused row and creates none. */
  @Transactional
  public Results.ImportSummary products(String subject, List<Requests.Product> rows) {
    var caller = tenants.caller(subject);
    var errors = refusedProducts(caller.tenantId(), rows);
    if (!errors.isEmpty()) throw Refusal.fields(errors);
    Instant at = Times.now(clock);
    rows.forEach(row -> catalog.add(caller, at, row));
    return new Results.ImportSummary(rows.size());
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
