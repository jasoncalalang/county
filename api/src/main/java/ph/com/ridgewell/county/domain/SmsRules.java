package ph.com.ridgewell.county.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.Optional;
import java.util.regex.Pattern;

/** The rules of texts to resellers that need no database and no provider (ADR 0028). */
public final class SmsRules {
  private SmsRules() {}

  /** Nobody is texted before the one or from the other on. */
  private static final LocalTime OPENS = LocalTime.of(7, 0);

  private static final LocalTime CLOSES = LocalTime.of(21, 0);

  /** So long after what it tells of a text still goes: one of the evening does in the morning. */
  private static final Duration WORTH = Duration.ofHours(18);

  /**
   * So many texts of one reseller in a Manila day go: each is a credit of the business. They are
   * counted among those committed when a round looks, so two made at the same moment can make it one
   * more.
   */
  static final int A_DAY = 6;

  /**
   * Most texts that one round of each pod sends: a round ends, and Semaphore takes 120 calls a
   * minute of an account, from all pods together.
   */
  public static final int ROUND = 20;

  /**
   * Most texts that one round sees to, with those that it closes unsent, which is a short
   * transaction each.
   */
  public static final int SEEN_TO_A_ROUND = 1000;

  /** Longest county waits for a whole answer of Semaphore's. */
  public static final Duration DEADLINE = Duration.ofSeconds(8);

  /** Most an answer of Semaphore's may hold, in bytes. */
  public static final int ANSWER_MAX = 65_536;

  /** Most a key may hold, in characters. */
  public static final int KEY_MAX = 100;

  /** Most a sender name may hold, in characters. */
  public static final int SENDER_MAX = 11;

  private static final Pattern KEY = Pattern.compile("[A-Za-z0-9]{8," + KEY_MAX + "}");
  private static final Pattern SENDER = Pattern.compile("[A-Za-z0-9]{1," + SENDER_MAX + "}");
  private static final Pattern STORED_NUMBER = Pattern.compile("\\+639[0-9]{9}");

  /** What a text tells. */
  public enum Kind implements Wire {
    CONFIRMED,
    CANCELLED
  }

  /** How a text stands. */
  public enum State implements Wire {
    /** To be sent once it is due. */
    PENDING,
    /** Its sending was begun. If nobody writes down what became of it, nobody knows. */
    SENDING,
    /** Semaphore took it. */
    SENT,
    /** Semaphore said that it did not. */
    FAILED,
    /** What Semaphore said is not clear, or it said nothing. */
    UNKNOWN,
    /** Not to be sent, for a {@link Reason}. */
    SKIPPED
  }

  /** Why a text was not sent. */
  public enum Reason implements Wire {
    /** The reseller's texts were turned off since. */
    SWITCHED_OFF,
    /** The reseller was blocked since. */
    BLOCKED,
    /** The business has no Semaphore account now, or its key was lost. */
    NOT_CONNECTED,
    /** The order is no longer as the text would say. */
    OVERTAKEN,
    /** What happened is too long ago. */
    EXPIRED,
    /** The reseller had enough texts that day. */
    LIMIT,
    /** What is stored is no number that can be texted. */
    NO_NUMBER,
    /** The words are none that may go. */
    REFUSED_TEXT
  }

  /** Whether texts go out at this moment. */
  public static boolean open(Instant now) {
    var time = LocalTime.ofInstant(now, Manila.ZONE);
    return !time.isBefore(OPENS) && time.isBefore(CLOSES);
  }

  /** When a text of something that happened then is to go, at the earliest. */
  public static Instant dueAt(Instant at) {
    if (open(at)) return at;
    var local = at.atZone(Manila.ZONE);
    var day = local.toLocalDate();
    return (local.toLocalTime().isBefore(OPENS) ? day : day.plusDays(1))
        .atTime(OPENS)
        .atZone(Manila.ZONE)
        .toInstant();
  }

  /** Whether what happened then is still worth a text now. */
  public static boolean worth(Instant at, Instant now) {
    return !at.isBefore(now.minus(WORTH));
  }

  /** A key of this form, or the refusal of what is none, which does not repeat it. */
  public static Secret key(Secret typed) {
    if (typed.matches(KEY)) return typed;
    throw new IllegalArgumentException(
        "Enter the API key as Semaphore shows it: letters and digits");
  }

  /** A sender name of this form or null for none, or the refusal, which does not repeat it. */
  public static String senderName(String typed) {
    if (typed == null || SENDER.matcher(typed).matches()) return typed;
    throw new IllegalArgumentException(
        "Enter a sender name registered with Semaphore: up to 11 letters and digits");
  }

  /** A stored mobile number as Semaphore takes it, if it has the form in which county stores one. */
  public static Optional<String> number(String stored) {
    return Optional.ofNullable(stored)
        .filter(number -> STORED_NUMBER.matcher(number).matches())
        .map(number -> number.substring(1));
  }
}
