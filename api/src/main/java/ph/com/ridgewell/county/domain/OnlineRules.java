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

  /** The least PayMongo takes. */
  private static final BigDecimal MINIMUM = new BigDecimal("1.00");

  /** Longest county waits for a whole answer of PayMongo's. */
  public static final Duration DEADLINE = Duration.ofSeconds(8);

  /** Most an answer of PayMongo's may hold, in bytes. */
  public static final int ANSWER_MAX = 1_048_576;

  /** Most an event of PayMongo's may hold, in bytes. */
  public static final int BODY_MAX = 262_144;

  /** So much later than county's clock an event may say it was signed. An old one is no matter. */
  public static final Duration AHEAD = Duration.ofMinutes(5);

  /**
   * So often a press on Pay looks at the order's session: make it again, expire it for another
   * amount, make one for that, and hand it out. Each time is one call at most, but for an expiry that
   * PayMongo refuses: the session is then read, which is a second one.
   */
  public static final int PASSES = 4;

  /** Until so long after a call to make a session, nobody makes another for the order. */
  public static final Duration CREATING_WAIT = Duration.ofSeconds(30);

  /** Until so long after Pay last began to expire a session, no press calls for it. */
  public static final Duration EXPIRY_WAIT = Duration.ofSeconds(30);

  /** So often at most county asks what became of a session, whoever opens its order again. */
  public static final Duration READ_EVERY = Duration.ofSeconds(60);

  /**
   * So long after it was begun a session whose making was never answered is given up: PayMongo
   * answers a request sent again as the same one for 24 hours, and later makes a second session.
   */
  public static final Duration CREATING_LOST = Duration.ofHours(23);

  /** Most an address of PayMongo's checkout may hold, in characters. */
  private static final int ADDRESS_MAX = 500;

  private static final Pattern ADDRESS = Pattern.compile("[!-~]+");
  private static final Pattern TEST_KEY = Pattern.compile("sk_test_[A-Za-z0-9]{8,}");
  private static final Pattern LIVE_KEY = Pattern.compile("sk_live_[A-Za-z0-9]{8,}");
  private static final Pattern PUBLIC_KEY = Pattern.compile("pk_.*");

  /** Whether money moves: an account of PayMongo has keys of each kind. */
  public enum Mode implements Wire {
    TEST,
    LIVE
  }

  /**
   * Where a session of PayMongo's is: one being made or open can still be paid. It ends paid,
   * expired at PayMongo, or given up by county, which then knows that nobody can pay it with money.
   */
  public enum SessionState implements Wire {
    CREATING,
    OPEN,
    PAID,
    EXPIRED,
    ABANDONED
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

  /** Whether an order can be paid online: it is neither cancelled nor marked, and owes enough. */
  public static boolean offered(
      PaymentRecords.OrderMoney money, OrderRules.Status status, boolean marked) {
    return status != OrderRules.Status.CANCELLED
        && !marked
        && money.due().compareTo(MINIMUM) >= 0;
  }

  /** Whether a payer may be sent to this address: a page under this origin, and no other. */
  public static boolean checkout(String address, String origin) {
    return address.length() <= ADDRESS_MAX
        && address.startsWith(origin + "/")
        && ADDRESS.matcher(address).matches();
  }

  /** An amount as PayMongo writes it. */
  public static long centavos(BigDecimal amount) {
    return PaymentRules.amount(amount).movePointRight(2).longValueExact();
  }

  /** An amount PayMongo wrote, or the refusal of what is none or more than an amount can be. */
  public static BigDecimal pesos(long centavos) {
    return PaymentRules.amount(BigDecimal.valueOf(centavos, 2));
  }

  /**
   * So much of what came is for the order it was paid for: what the order still owes at most, and
   * nothing once it takes no money. The rest is the reseller's credit.
   */
  public static Optional<BigDecimal> line(BigDecimal came, BigDecimal due, boolean takesMoney) {
    if (!takesMoney || due.signum() == 0) return Optional.empty();
    return Optional.of(came.min(due));
  }
}
