package ph.com.ridgewell.county.domain;

import java.time.Instant;

/** The rules of notifications that need no database (ADR 0028). */
public final class NotificationRules {
  private NotificationRules() {}

  /** What happened. Each was done by the other side: nobody is told of what a member did. */
  public enum Kind implements Wire {}

  /** The earliest event a list at this moment still shows. */
  public static Instant shownSince(Instant now) {
    throw new UnsupportedOperationException();
  }
}
