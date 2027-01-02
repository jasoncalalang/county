package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.stream.Stream;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import ph.com.ridgewell.county.domain.Secret;

/**
 * Seals the secrets of a tenant before they are stored, under a key of the deployment (ADR 0027, 6),
 * with AES-256-GCM as {@code v1.<key id>.<base64 of nonce, ciphertext and tag>}. The business, the
 * hook and the purpose are authenticated with each value, so one copied elsewhere does not open. A
 * deployment without the key has a box that seals and opens nothing.
 */
@ApplicationScoped
public class SecretBox {
  private static final String VERSION = "v1";
  private static final int KEY_BYTES = 32;
  private static final int NONCE_BYTES = 12;
  private static final int TAG_BITS = 128;
  private static final SecureRandom RANDOM = new SecureRandom();

  /** What a sealed value is for. */
  public enum Purpose {
    KEY,
    WEBHOOK,
    /** The key of a Semaphore account. */
    SMS
  }

  /** Where a sealed value belongs: it opens nowhere else. */
  public record Place(long tenantId, String hook, Purpose purpose) {
    private byte[] authenticated() {
      return (tenantId + "." + hook + "." + purpose).getBytes(StandardCharsets.UTF_8);
    }
  }

  /** A key of the deployment, and the name by which a value says that it is sealed under it. */
  private record Key(String id, SecretKey key) {}

  private final Optional<Key> current;
  private final Optional<Key> previous;

  @Inject
  SecretBox(
      @ConfigProperty(name = "county.secrets-key") Optional<String> current,
      @ConfigProperty(name = "county.secrets-key-previous") Optional<String> previous) {
    this.current = current.map(text -> key("COUNTY_SECRETS_KEY", text));
    this.previous = previous.map(text -> key("COUNTY_SECRETS_KEY_PREVIOUS", text));
  }

  /** Whether the deployment has a key to seal with. */
  public boolean available() {
    return current.isPresent();
  }

  /** Whether this value is sealed under the key that seals now. */
  boolean isCurrent(String sealed) {
    return current.filter(key -> sealed.startsWith(prefix(key))).isPresent();
  }

  public String seal(Secret secret, Place place) {
    Key key = current.orElseThrow(() -> new IllegalStateException("There is no sealing key"));
    byte[] nonce = new byte[NONCE_BYTES];
    RANDOM.nextBytes(nonce);
    try {
      byte[] sealed =
          cipher(Cipher.ENCRYPT_MODE, key, nonce, place)
              .doFinal(secret.reveal().getBytes(StandardCharsets.UTF_8));
      byte[] all = ByteBuffer.allocate(nonce.length + sealed.length).put(nonce).put(sealed).array();
      return prefix(key) + Base64.getEncoder().encodeToString(all);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("A secret was not sealed", e);
    }
  }

  /**
   * The secret, or nothing: for a value sealed for another place, altered, or under a key that is
   * not given.
   */
  public Optional<Secret> open(String sealed, Place place) {
    if (!available()) return Optional.empty();
    return Stream.of(current, previous)
        .flatMap(Optional::stream)
        .filter(key -> sealed.startsWith(prefix(key)))
        .findFirst()
        .flatMap(key -> open(key, sealed.substring(prefix(key).length()), place));
  }

  private static Optional<Secret> open(Key key, String text, Place place) {
    try {
      byte[] all = Base64.getDecoder().decode(text);
      // Base64 can write the same bytes in more than one way, and a value is stored in one.
      if (all.length < NONCE_BYTES || !Base64.getEncoder().encodeToString(all).equals(text))
        return Optional.empty();
      byte[] nonce = Arrays.copyOf(all, NONCE_BYTES);
      byte[] opened =
          cipher(Cipher.DECRYPT_MODE, key, nonce, place)
              .doFinal(all, NONCE_BYTES, all.length - NONCE_BYTES);
      return Optional.of(new Secret(new String(opened, StandardCharsets.UTF_8)));
    } catch (GeneralSecurityException | IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  private static Cipher cipher(int mode, Key key, byte[] nonce, Place place)
      throws GeneralSecurityException {
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(mode, key.key(), new GCMParameterSpec(TAG_BITS, nonce));
    cipher.updateAAD(place.authenticated());
    return cipher;
  }

  private static String prefix(Key key) {
    return VERSION + "." + key.id() + ".";
  }

  /** The refusal names the variable and has no cause: a cause could quote the key. */
  private static Key key(String variable, String text) {
    byte[] bytes;
    try {
      bytes = Base64.getDecoder().decode(text);
    } catch (IllegalArgumentException e) {
      bytes = new byte[0];
    }
    if (bytes.length != KEY_BYTES)
      throw new IllegalStateException(variable + " is not 32 bytes in base64");
    return new Key(id(bytes), new SecretKeySpec(bytes, "AES"));
  }

  /** The start of the key's digest: it says which key, and nothing of it. */
  private static String id(byte[] key) {
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256").digest(key);
      return HexFormat.of().formatHex(digest, 0, 4);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }
}
