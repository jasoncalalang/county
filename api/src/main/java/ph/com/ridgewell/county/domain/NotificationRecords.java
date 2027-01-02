package ph.com.ridgewell.county.domain;

import java.time.Instant;

/** What the services of notifications answer (ADR 0028). */
public final class NotificationRecords {
  private NotificationRecords() {}

  /**
   * Something the other side did, named as it is now.
   *
   * @param orderId null for a declined quote, and its number with it
   * @param quoteId null but for an answer to a quote, and its number with it
   * @param unread whether it is above what the member who asks marked as read
   */
  public record Notification(
      long id,
      NotificationRules.Kind kind,
      Instant at,
      Long orderId,
      Long orderNumber,
      Long quoteId,
      Long quoteNumber,
      long resellerId,
      String resellerName,
      long branchId,
      boolean unread) {}

  /** How much a member has not read, {@link NotificationRules#UNREAD_MOST} for that or more. */
  public record Unread(long count) {}

  /**
   * What a member wants by email.
   *
   * @param email whether what happens is mailed to them
   * @param emailAvailable whether this server can send any
   */
  public record Setting(boolean email, boolean emailAvailable) {}
}
