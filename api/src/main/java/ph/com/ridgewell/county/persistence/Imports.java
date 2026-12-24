package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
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

  /** Creates a product for each row, or names every refused row and creates none. */
  @Transactional
  public Results.ImportSummary products(String subject, List<Requests.Product> rows) {
    Map<String, String> errors = new HashMap<>();
    for (int i = 0; i < rows.size(); i++) {
      String row = "rows[" + i + "].";
      try {
        catalog.createProduct(subject, rows.get(i));
      } catch (Refusal refusal) {
        if (refusal.kind() != Refusal.Kind.INVALID) throw refusal;
        refusal.errors().forEach((field, message) -> errors.put(row + field, message));
      }
    }
    if (!errors.isEmpty()) throw Refusal.fields(errors);
    return new Results.ImportSummary(rows.size());
  }
}
