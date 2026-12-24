package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
    Map<String, String> errors = new HashMap<>();
    for (int i = 0; i < rows.size(); i++) {
      String field = "rows[" + i + "].minOrderQuantity";
      var row = rows.get(i);
      // A row with no minimum gets none, which every unit allows.
      if (row.minOrderQuantity() != null)
        Catalog.minimumRefusal(row.unit(), row.minOrderQuantity())
            .ifPresent(message -> errors.put(field, message));
    }
    if (!errors.isEmpty()) throw Refusal.fields(errors);
    Instant at = Times.now(clock);
    rows.forEach(row -> catalog.add(caller, at, row));
    return new Results.ImportSummary(rows.size());
  }
}
