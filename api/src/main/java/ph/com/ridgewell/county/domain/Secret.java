package ph.com.ridgewell.county.domain;

import java.util.regex.Pattern;

/**
 * A text nobody may read by accident: a provider's key, or what it signs with. It prints as {@code
 * [secret]}, so a log, a message or a record that holds one says nothing of it.
 */
public final class Secret {
  private final String text;

  public Secret(String text) {
    this.text = text;
  }

  /** The text itself, for the few that seal it or send it where it belongs. */
  public String reveal() {
    throw new UnsupportedOperationException();
  }

  public int length() {
    throw new UnsupportedOperationException();
  }

  /** Whether the whole text has this form, for who judges it without reading it. */
  public boolean matches(Pattern form) {
    throw new UnsupportedOperationException();
  }
}
