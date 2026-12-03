package ph.com.ridgewell.county.domain;

/** Where a list page starts: the sort key of the last row of the page before it. */
public final class Paging {
  private Paging() {}

  /** Products come active first, then by id. */
  public record ProductKey(boolean active, long id) {}

  /** Resellers come by lower-cased name, then by id. The name is the database's own lower(). */
  public record ResellerKey(String lowerName, long id) {}
}
