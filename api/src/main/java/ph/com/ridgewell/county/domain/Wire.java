package ph.com.ridgewell.county.domain;

import java.util.Locale;

/**
 * A status or actor enum as the columns and the API spell it: its lowercase name. This is the one
 * place an enum becomes that text.
 */
public interface Wire {
  String name();

  default String wire() {
    return name().toLowerCase(Locale.ROOT);
  }
}
