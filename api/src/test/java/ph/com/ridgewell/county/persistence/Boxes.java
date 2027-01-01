package ph.com.ridgewell.county.persistence;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;

/** Boxes under keys a test makes for itself. */
public final class Boxes {
  private Boxes() {}

  /** A new key, as a deployment gives it. */
  public static String key() {
    byte[] key = new byte[32];
    new SecureRandom().nextBytes(key);
    return Base64.getEncoder().encodeToString(key);
  }

  /** The box of a deployment that has this key and none before it. */
  public static SecretBox of(String key) {
    return new SecretBox(Optional.of(key), Optional.empty());
  }
}
