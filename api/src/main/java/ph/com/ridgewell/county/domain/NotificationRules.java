package ph.com.ridgewell.county.domain;

import java.time.Duration;
import java.time.Instant;

/** The rules of notifications that need no database (ADR 0028). */
public final class NotificationRules {
  private NotificationRules() {}

  /** So long after its event a notification is listed. None is ever deleted. */
  private static final Duration SHOWN = Duration.ofDays(30);

  /** So many unread are counted: more than these show as no other number. */
  public static final int UNREAD_MOST = 100;

  /** So many events, and then so many emails, one round sees to; the next goes on from there. */
  public static final int ROUND = 20;

  /** So long the mail server has to take one email, from the first word to the last. */
  public static final Duration MAIL_DEADLINE = Duration.ofSeconds(10);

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

  /** What happened. Each was done by the other side: nobody is told of what a member did. */
  public enum Kind implements Wire {
    ORDER_PLACED,
    ORDER_CANCELLED,
    QUOTE_ACCEPTED,
    QUOTE_DECLINED,
    DISCREPANCY_REPORTED,
    PAID_ONLINE
  }

  /** Whether a stored address is one that an email can be handed to a mail server for. */
  public static boolean mailable(String address) {
    throw new UnsupportedOperationException();
  }

  /** The earliest event a list at this moment still shows. */
  public static Instant shownSince(Instant now) {
    return now.minus(SHOWN);
  }
}
