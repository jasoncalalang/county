package ph.com.ridgewell.county.persistence;

import jakarta.persistence.Query;
import java.util.Optional;

/**
 * Which branches a list is of: one, those that are open, or every one. It is a condition of the
 * code's own on the column that holds the branch, and the id it is bound to; the query has
 * {@code :tenant} too.
 */
record OfBranch(Optional<Long> one, boolean closedToo) {
  static final OfBranch OPEN = new OfBranch(Optional.empty(), false);
  static final OfBranch EVERY = new OfBranch(Optional.empty(), true);

  static OfBranch one(long id) {
    return new OfBranch(Optional.of(id), true);
  }

  String on(String column) {
    if (one.isPresent()) return " and " + column + " = :branch";
    if (closedToo) return "";
    return " and "
        + column
        + " in (select open.id from Branch open where open.tenantId = :tenant"
        + " and open.active = true)";
  }

  void bind(Query query) {
    one.ifPresent(branch -> query.setParameter("branch", branch));
  }
}
