package ph.com.ridgewell.county.domain;

import java.util.Optional;

/** What a list page asks for: how many rows, and where it starts. */
public final class Paging {
  private Paging() {}

  public static final int DEFAULT_LIMIT = 50;
  public static final int MAX_LIMIT = 200;

  /** The page after {@code after}, or the first page when it is empty, of at most {@code limit} rows. */
  public record Request<K>(int limit, Optional<K> after) {}

  /** Products come active first, then by id. */
  public record ProductKey(boolean active, long id) {}

  /** Resellers come by lower-cased name, then by id. The name is the database's own lower(). */
  public record ResellerKey(String lowerName, long id) {}
}
