package ph.com.ridgewell.county.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.regex.Pattern;

/** The rules of notifications that need no database (ADR 0028). */
public final class NotificationRules {
  private NotificationRules() {}

  /** So long after its event a notification is listed. None is ever deleted. */
  private static final Duration SHOWN = Duration.ofDays(30);

  /** So many unread are counted: more than these show as no other number. */
  public static final int UNREAD_MOST = 100;

  /**
   * So many events, of whichever business, one round sees to; the next goes on from there. It is far
   * more than wait in an ordinary half minute, so that the many of one link that make no email hold
   * up nobody's.
   */
  public static final int EVENTS_A_ROUND = 1000;

  /**
   * So many emails one round sends, after that, oldest first over all businesses; the next goes on
   * from there.
   */
  public static final int ROUND = 20;

  /**
   * So many events of one reseller in a Manila day make email; the rest are in the list only, so
   * that a link which places and cancels without end fills no mailbox. They are counted among those
   * committed when a round looks: one that commits late, with an id given before, can make it one
   * more, which does no harm.
   */
  public static final int EMAIL_EVENTS_A_DAY = 10;

  /**
   * So many emails the events of one business in a Manila day make, because all businesses share the
   * quota of one mail server. An event whose emails would pass it makes none, that day or later. They
   * are counted among those committed when a round looks: each other pod that sees to an event in that
   * moment can add the emails of that one.
   */
  public static final int EMAILS_A_DAY = 100;

  /**
   * So many of them the events of one reseller make, so that one link does not use up the day of
   * everybody else. While they made none, one goes to all who want it although those are more.
   */
  public static final int EMAILS_OF_A_RESELLER_A_DAY = 50;

  /** So long after its event an email still goes, or is tried again. */
  private static final Duration EMAIL_WORTH = Duration.ofHours(24);

  /**
   * So long after an email's sending was begun, and nobody wrote what became of it, it is begun
   * again: whoever began it is gone. It may have gone out, so it can arrive twice.
   */
  private static final Duration EMAIL_STALE = Duration.ofMinutes(10);

  /**
   * So long the mail server has to take one email, from the first word to the last. Then it is hung
   * up on, whatever it was saying.
   */
  public static final Duration MAIL_DEADLINE = Duration.ofSeconds(10);

  /** One @, and around it no space, no character that is not seen and none that ends an address. */
  private static final Pattern ADDRESS =
      Pattern.compile("[^\\p{Z}\\p{C}<>(),;:\"\\[\\]\\\\@]+@[^\\p{Z}\\p{C}<>(),;:\"\\[\\]\\\\@]+");

  /** How an email to one member stands. */
  public enum EmailState implements Wire {
    /** To be sent, at once or after a while. */
    PENDING,
    /** Being sent, or its sending was begun and nobody knows what became of it. */
    SENDING,
    SENT,
    /** Not to be sent any more. */
    SKIPPED
  }

  /**
   * The Manila day of something that happened, as it stands when a round looks: how many events of
   * the same reseller came before it, and how many emails its business's events and that reseller's
   * have made, whatever became of them.
   */
  public record EmailDay(long earlierOfReseller, long madeOfBusiness, long madeOfReseller) {}

  /** What happened. Each was done by the other side: nobody is told of what a member did. */
  public enum Kind implements Wire {
    ORDER_PLACED,
    ORDER_CANCELLED,
    QUOTE_ACCEPTED,
    QUOTE_DECLINED,
    DISCREPANCY_REPORTED,
    PAID_ONLINE
  }

  /** Whether what happened then is still worth an email now. */
  public static boolean worthEmail(Instant at, Instant now) {
    return !at.isBefore(now.minus(EMAIL_WORTH));
  }

  /** Whether an event of such a day makes an email for each of so many who want it, or for nobody. */
  public static boolean makesEmail(EmailDay day, int wanting) {
    return day.earlierOfReseller() < EMAIL_EVENTS_A_DAY
        && day.madeOfBusiness() + wanting <= EMAILS_A_DAY
        && (day.madeOfReseller() == 0
            || day.madeOfReseller() + wanting <= EMAILS_OF_A_RESELLER_A_DAY);
  }

  /** An email whose sending was begun by then is begun again. */
  public static Instant staleSince(Instant now) {
    return now.minus(EMAIL_STALE);
  }

  /** How long an email waits that was tried so many times and did not go. */
  public static Duration retryAfter(int tries) {
    return switch (tries) {
      case 1 -> Duration.ofMinutes(1);
      case 2 -> Duration.ofMinutes(5);
      case 3 -> Duration.ofMinutes(25);
      default -> Duration.ofHours(2);
    };
  }

  /**
   * Whether a stored address is one address and nothing else. It is a description that Google gave,
   * which nobody checked: a line break would start a header, and brackets, commas and quotes would
   * name somebody else. An address that needs quotes gets no email.
   */
  public static boolean mailable(String address) {
    return address != null && ADDRESS.matcher(address).matches();
  }

  /** The earliest event a list at this moment still shows. */
  public static Instant shownSince(Instant now) {
    return now.minus(SHOWN);
  }
}
