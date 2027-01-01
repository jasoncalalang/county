package ph.com.ridgewell.county.domain;

import java.time.LocalDate;
import ph.com.ridgewell.county.domain.NotificationRules.Kind;

/** The words of an email to a member (ADR 0028). */
public final class NotificationLetters {
  private NotificationLetters() {}

  /** An email: one line, and plain text. */
  public record Letter(String subject, String text) {}

  /** The letter of something that happened. */
  public static Letter letter(
      Kind kind, long number, LocalDate deliveryDate, long id, String publicUrl) {
    throw new UnsupportedOperationException();
  }
}
