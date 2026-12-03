package ph.com.ridgewell.county.persistence;

import jakarta.persistence.Query;
import java.util.Optional;

/**
 * Searching a name: a case-insensitive substring, with the search text taken literally. The
 * database lower-cases both sides, so it and not Java decides what a letter's lower case is.
 */
final class Search {
  private Search() {}

  private static final char ESCAPE = '\\';

  /** The text wrapped in % for LIKE, with \\, % and _ escaped so that they match themselves. */
  static String pattern(String text) {
    var escaped = new StringBuilder("%");
    for (char c : text.toCharArray()) {
      if (c == ESCAPE || c == '%' || c == '_') escaped.append(ESCAPE);
      escaped.append(c);
    }
    return escaped.append('%').toString();
  }

  /** The JPQL condition that {@code expression} contains the text bound to {@code :pattern}. */
  static String matches(String expression) {
    return "lower(" + expression + ") like lower(:pattern) escape '" + ESCAPE + "'";
  }

  /** Binds the search text, if there is one, as the pattern the {@link #matches} condition uses. */
  static void bind(Query query, Optional<String> search) {
    search.ifPresent(text -> query.setParameter("pattern", pattern(text)));
  }
}
