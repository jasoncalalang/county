package ph.com.ridgewell.county.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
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
    return text;
  }

  public int length() {
    return text.length();
  }

  /** Whether the whole text has this form, for who judges it without reading it. */
  public boolean matches(Pattern form) {
    return form.matcher(text).matches();
  }

  /** In a time that does not tell how much of the two is the same. */
  @Override
  public boolean equals(Object other) {
    return other instanceof Secret secret && MessageDigest.isEqual(bytes(), secret.bytes());
  }

  /** The same for every secret: one of the text would say something of it. */
  @Override
  public int hashCode() {
    return 0;
  }

  @Override
  public String toString() {
    return "[secret]";
  }

  private byte[] bytes() {
    return text.getBytes(StandardCharsets.UTF_8);
  }
}
