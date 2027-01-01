package ph.com.ridgewell.county.persistence;

import java.security.SecureRandom;
import java.util.Base64;

/** The random part of an address nobody may guess: a reseller's order link, and a PayMongo endpoint. */
final class Tokens {
  private static final SecureRandom RANDOM = new SecureRandom();

  private Tokens() {}

  /** 128 random bits in 22 URL-safe characters. */
  static String random() {
    byte[] bytes = new byte[16];
    RANDOM.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }
}
