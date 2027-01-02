package ph.com.ridgewell.county.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Function;
import java.util.regex.Pattern;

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

  /** Audit entries come by id, newest first. */
  public record AuditKey(long id) {}

  /** Stock comes by product, then by variant, then by branch. */
  public record StockKey(long productId, long variantId, long branchId) {}

  /** The movements of a variant come by id, newest first. */
  public record MovementKey(long id) {}

  /** What was made comes by id, newest first. */
  public record RunKey(long id) {}

  /** Transfers come by id, newest first. */
  public record TransferKey(long id) {}

  /** The payments of a reseller come by id, newest first. */
  public record PaymentKey(long id) {}

  /** What a member is told of comes by id, newest first. */
  public record NotificationKey(long id) {}

  /** The texts to resellers come by id, newest first. */
  public record SmsKey(long id) {}

  /** Purchase orders come by number, newest first. */
  public record PurchaseKey(long number) {}

  /** What is to come comes by the day it is expected, null for none, then by number. */
  public record ReceivingKey(LocalDate expectedOn, long number) {}

  /**
   * A page from the rows a query read with {@code limit + 1} as its limit. The extra row only says
   * that there is a next page: it is not returned, and the key of the last row returned is the
   * cursor. {@code items} turns the rows of the page into what the page holds.
   */
  public static <R, T, K> Results.Page<T, K> page(
      List<R> read, int limit, Function<List<R>, List<T>> items, Function<R, K> key) {
    boolean more = read.size() > limit;
    List<R> page = more ? read.subList(0, limit) : read;
    return new Results.Page<>(items.apply(page), more ? key.apply(page.getLast()) : null);
  }

  /**
   * The number a search text names: digits, written as the screen writes it ({@code prefix} is
   * {@code #} for an order and {@code #Q} for a quote, and may be left out, with its {@code #} or
   * not, in any case), or none.
   */
  public static OptionalLong number(String text, String prefix) {
    for (String lead : new String[] {prefix, prefix.substring(1), ""}) {
      if (!text.regionMatches(true, 0, lead, 0, lead.length())) continue;
      String digits = text.substring(lead.length());
      if (!DIGITS.matcher(digits).matches()) continue;
      long number = Long.parseLong(digits);
      return number >= 1 ? OptionalLong.of(number) : OptionalLong.empty();
    }
    return OptionalLong.empty();
  }

  /** At most eighteen digits, so the number is always a long. */
  private static final Pattern DIGITS = Pattern.compile("[0-9]{1,18}");
}
