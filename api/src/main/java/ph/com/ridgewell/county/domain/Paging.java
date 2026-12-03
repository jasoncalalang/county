package ph.com.ridgewell.county.domain;

import java.util.Optional;
import java.util.OptionalLong;

/** What a list page asks for: how many rows, and where it starts. */
public final class Paging {
  private Paging() {}

  public static final int DEFAULT_LIMIT = 50;
  public static final int MAX_LIMIT = 200;
  public static final int MAX_SEARCH = 80;

  /**
   * The page after {@code after}, or the first page when it is empty, of at most {@code limit}
   * rows, among the rows that match {@code search} when there is one: trimmed text, 1 to {@link
   * #MAX_SEARCH} characters.
   */
  public record Request<K>(int limit, Optional<K> after, Optional<String> search) {}

  /** Products come active first, then by id. */
  public record ProductKey(boolean active, long id) {}

  /** Resellers come by lower-cased name, then by id. The name is the database's own lower(). */
  public record ResellerKey(String lowerName, long id) {}

  /** Orders come by status as {@link OrderRules.Status} declares it, then by number, newest first. */
  public record OrderKey(OrderRules.Status status, long number) {}

  /** Quotes come by number, newest first. */
  public record QuoteKey(long number) {}

  /**
   * The number a search text names: digits, written as the screen writes it ({@code prefix} is
   * {@code #} for an order and {@code #Q} for a quote, and may be left out, with its {@code #} or
   * not, in any case), or none.
   */
  public static OptionalLong number(String text, String prefix) {
    throw new UnsupportedOperationException();
  }
}
