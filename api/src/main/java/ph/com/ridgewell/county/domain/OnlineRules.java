package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Optional;
import java.util.regex.Pattern;

/** The rules of online payments that need no database and no provider (ADR 0027). */
public final class OnlineRules {
  private OnlineRules() {}

  /** Most a secret key may hold, in characters. */
  public static final int KEY_MAX = 200;

  /** Longest county waits for a whole answer of PayMongo's. */
  public static final Duration DEADLINE = Duration.ofSeconds(8);

  /** Most an answer of PayMongo's may hold, in bytes. */
  public static final int ANSWER_MAX = 1_048_576;

  private static final Pattern TEST_KEY = Pattern.compile("sk_test_[A-Za-z0-9]{8,}");
  private static final Pattern LIVE_KEY = Pattern.compile("sk_live_[A-Za-z0-9]{8,}");
  private static final Pattern PUBLIC_KEY = Pattern.compile("pk_.*");

  /** Whether money moves: an account of PayMongo has keys of each kind. */
  public enum Mode implements Wire {
    TEST,
    LIVE
  }

  /** The mode of a secret key by its form, or the refusal of what is none, which does not repeat it. */
  public static Mode mode(Secret key) {
    if (key.length() <= KEY_MAX) {
      if (key.matches(TEST_KEY)) return Mode.TEST;
      if (key.matches(LIVE_KEY)) return Mode.LIVE;
      if (key.matches(PUBLIC_KEY))
        throw new IllegalArgumentException(
            "This is the public key. Enter the secret key, which starts with sk_");
    }
    throw new IllegalArgumentException(
        "Enter the secret key as PayMongo shows it, starting with sk_test_ or sk_live_");
  }

  static boolean offered(
      PaymentRecords.OrderMoney money, OrderRules.Status status, boolean marked) {
    throw new UnsupportedOperationException();
  }

  static long centavos(BigDecimal amount) {
    throw new UnsupportedOperationException();
  }

  static BigDecimal pesos(long centavos) {
    throw new UnsupportedOperationException();
  }

  static Optional<BigDecimal> line(BigDecimal came, BigDecimal due, boolean takesMoney) {
    throw new UnsupportedOperationException();
  }
}
