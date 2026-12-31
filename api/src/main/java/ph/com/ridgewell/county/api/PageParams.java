package ph.com.ridgewell.county.api;

import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.core.UriInfo;
import java.util.Optional;
import java.util.regex.Pattern;
import ph.com.ridgewell.county.domain.LotRules;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.domain.Requests;

/**
 * The paging parameters of a list request, read from the raw query so that a parameter that is
 * present but empty is seen and refused, like a bad one. A refusal is a 422 on the parameter's
 * name and never repeats what was sent.
 */
final class PageParams {
  private PageParams() {}

  private static final String LIMIT = "Use a number from 1 to 200";
  private static final String AFTER = "Use the nextCursor of the previous page";
  private static final String LOW = "Use true, or leave it out";
  private static final String DAYS = "Use 7, 30, 60 or 90";
  private static final String BRANCH = "Choose a branch";
  private static final String SEARCH = "Use 1 to 80 characters";

  /** Digits only and at most three of them, so nothing reaches parseInt that could overflow it. */
  private static final Pattern WHOLE_NUMBER = Pattern.compile("[0-9]{1,3}");

  private static final Pattern ID = Pattern.compile("[0-9]{1,19}");

  static <K> Paging.Request<K> read(UriInfo uri, Cursors.Codec<K> codec) {
    var position = position(uri, codec);
    return new Paging.Request<>(
        position.limit(), position.after(), search(raw(uri.getQueryParameters(), "q")));
  }

  /** The paging parameters of a list that has no search: a `q` is ignored like any unknown one. */
  static <K> Paging.Request<K> position(UriInfo uri, Cursors.Codec<K> codec) {
    var query = uri.getQueryParameters();
    return new Paging.Request<>(
        limit(raw(query, "limit")), after(raw(query, "after"), codec), Optional.empty());
  }

  /** Whether the stock list is only of the variants to order again: `low=true` or nothing. */
  static boolean low(UriInfo uri) {
    String text = raw(uri.getQueryParameters(), "low");
    if (text != null && !text.equals("true")) throw Problem.field("low", LOW);
    return text != null;
  }

  /** How many days ahead to look for what expires: one of the choices, or the usual one. */
  static int days(UriInfo uri) {
    String text = raw(uri.getQueryParameters(), "days");
    if (text == null) return LotRules.DEFAULT_DAYS;
    return LotRules.DAYS.stream()
        .filter(days -> String.valueOf(days).equals(text))
        .findFirst()
        .orElseThrow(() -> Problem.field("days", DAYS));
  }

  /**
   * The branch an address names, or none. It is read as text, since a parameter typed as a number
   * answers 404 for one that is none.
   */
  static Requests.NamedBranch branch(UriInfo uri) {
    String text = raw(uri.getQueryParameters(), "branchId");
    if (text == null) return new Requests.NamedBranch(Optional.empty());
    if (!ID.matcher(text).matches()) throw Problem.field("branchId", BRANCH);
    try {
      long id = Long.parseLong(text);
      if (id > 0) return new Requests.NamedBranch(Optional.of(id));
    } catch (NumberFormatException tooLong) {
      // Nineteen digits hold a little more than a long does.
    }
    throw Problem.field("branchId", BRANCH);
  }

  /** The first value of a parameter, empty text for `name=`, and null when it is absent. */
  private static String raw(MultivaluedMap<String, String> query, String name) {
    if (!query.containsKey(name)) return null;
    String value = query.getFirst(name);
    return value == null ? "" : value;
  }

  private static int limit(String text) {
    if (text == null) return Paging.DEFAULT_LIMIT;
    if (!WHOLE_NUMBER.matcher(text).matches()) throw Problem.field("limit", LIMIT);
    int limit = Integer.parseInt(text);
    if (limit < 1 || limit > Paging.MAX_LIMIT) throw Problem.field("limit", LIMIT);
    return limit;
  }

  private static <K> Optional<K> after(String text, Cursors.Codec<K> codec) {
    if (text == null) return Optional.empty();
    return Optional.of(codec.decode(text).orElseThrow(() -> Problem.field("after", AFTER)));
  }

  /** The text to find, trimmed: 1 to 80 characters, and no NUL, which PostgreSQL refuses. */
  private static Optional<String> search(String text) {
    if (text == null) return Optional.empty();
    String trimmed = text.strip();
    if (trimmed.isEmpty()
        || trimmed.codePointCount(0, trimmed.length()) > Paging.MAX_SEARCH
        || text.indexOf('\0') >= 0) throw Problem.field("q", SEARCH);
    return Optional.of(trimmed);
  }
}
