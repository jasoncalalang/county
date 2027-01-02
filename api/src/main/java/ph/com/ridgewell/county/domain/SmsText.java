package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The words of a text to a reseller (ADR 0028): plain facts of their own order, and of what anybody
 * typed only the business's name, cut down so far that it can read as no address. They begin with
 * "Order", because Semaphore drops a text that begins with "TEST".
 */
public final class SmsText {
  private SmsText() {}

  /** Most of a business's name, in characters. */
  private static final int NAME_MAX = 30;

  /** One SMS, and so one credit of the business. */
  private static final int TEXT_MAX = 160;

  /** A business that none of its name is left of. */
  private static final String NO_NAME = "your supplier";

  /** The letters of GSM 7, which a text of 160 characters can have, besides the 52 plain ones. */
  private static final String LETTERS = "èéùìòÇØøÅåÆæßÉÄÖÑÜäöñüà";

  private static final Pattern NOT_OF_A_NAME =
      Pattern.compile("[^A-Za-z0-9 &'\\-" + LETTERS + "]");

  /** What of GSM 7 is seen, without what it writes as two characters. */
  private static final Pattern GSM =
      Pattern.compile("[A-Za-z0-9 @£$¥Δ_ΦΓΛΩΠΨΣΘΞ!\"#¤%&'()*+,\\-./:;<=>?¡§¿" + LETTERS + "]+");

  private static final Pattern TEST = Pattern.compile("(?i)test.*");

  /** What a phone, or a network that blocks links, could take for an address. */
  private static final Pattern ADDRESS = Pattern.compile("(?i)\\p{L}\\.\\p{L}|//|www|@");

  private static final DateTimeFormatter DAY =
      DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US);

  /** That the business confirmed an order. */
  public static String confirmed(
      String business, long orderNumber, LocalDate deliveryDate, BigDecimal total) {
    return order(business, orderNumber)
        + " is confirmed for delivery on "
        + DAY.format(deliveryDate)
        + ". Total P"
        + String.format(Locale.US, "%,.2f", total)
        + ".";
  }

  /** That the business cancelled an order. */
  public static String cancelled(String business, long orderNumber) {
    return order(business, orderNumber) + " was cancelled by the supplier.";
  }

  /**
   * Whether a finished text may go: it is one SMS, Semaphore does not drop it, and nothing in it has
   * the shape of an address.
   */
  public static boolean sendable(String text) {
    return text.length() <= TEXT_MAX
        && GSM.matcher(text).matches()
        && !TEST.matcher(text).matches()
        && !ADDRESS.matcher(text).find();
  }

  private static String order(String business, long number) {
    return "Order " + number + " from " + name(business);
  }

  /**
   * What a text calls a business: what is left of its name, its spaces made single. No name leaves
   * anything that {@link #sendable} refuses.
   */
  private static String name(String business) {
    String kept =
        NOT_OF_A_NAME
            .matcher(business.replaceAll("\\s", " "))
            .replaceAll("")
            .replaceAll("(?i)www", "")
            .replaceAll(" +", " ")
            .strip();
    String cut = kept.substring(0, Math.min(kept.length(), NAME_MAX)).strip();
    return cut.isEmpty() ? NO_NAME : cut;
  }
}
