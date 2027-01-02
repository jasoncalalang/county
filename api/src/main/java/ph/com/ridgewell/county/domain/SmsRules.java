package ph.com.ridgewell.county.domain;

import java.time.Instant;
import java.util.Optional;

/** The rules of texts to resellers that need no database and no provider (ADR 0028). */
public final class SmsRules {
  private SmsRules() {}

  /** What a text tells. */
  public enum Kind implements Wire {}

  /** How a text stands. */
  public enum State implements Wire {}

  /** Why a text was not sent. */
  public enum Reason implements Wire {}

  /** Whether texts go out at this moment. */
  public static boolean open(Instant now) {
    throw new UnsupportedOperationException();
  }

  /** When a text of something that happened then is to go, at the earliest. */
  public static Instant dueAt(Instant at) {
    throw new UnsupportedOperationException();
  }

  /** Whether what happened then is still worth a text now. */
  public static boolean worth(Instant at, Instant now) {
    throw new UnsupportedOperationException();
  }

  /** A key of this form, or the refusal of what is none, which does not repeat it. */
  public static Secret key(Secret typed) {
    throw new UnsupportedOperationException();
  }

  /** A sender name of this form or null for none, or the refusal, which does not repeat it. */
  public static String senderName(String typed) {
    throw new UnsupportedOperationException();
  }

  /** A stored mobile number as Semaphore takes it, if it has the form in which county stores one. */
  public static Optional<String> number(String stored) {
    throw new UnsupportedOperationException();
  }
}
