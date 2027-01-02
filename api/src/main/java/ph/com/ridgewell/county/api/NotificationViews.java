package ph.com.ridgewell.county.api;

import org.eclipse.microprofile.openapi.annotations.media.Schema;
import ph.com.ridgewell.county.domain.NotificationRecords;

/** The wire form of what members are told of (ADR 0028). */
public final class NotificationViews {
  private NotificationViews() {}

  @Schema(name = "NotificationView", description = "Something a reseller or a payer did")
  public record Notification(
      long id,
      @Schema(
              enumeration = {
                "order_placed",
                "order_cancelled",
                "quote_accepted",
                "quote_declined",
                "discrepancy_reported",
                "paid_online"
              })
          String kind,
      @Schema(format = "date-time") String at,
      @Schema(nullable = true, description = "Null for a declined quote") Long orderId,
      @Schema(nullable = true, description = "Null for a declined quote") Long orderNumber,
      @Schema(nullable = true, description = "Null unless a quote was answered") Long quoteId,
      @Schema(nullable = true, description = "Null unless a quote was answered") Long quoteNumber,
      long resellerId,
      @Schema(description = "The name of the reseller now") String resellerName,
      long branchId,
      @Schema(description = "Whether the caller has not marked it as read") boolean unread) {}

  @Schema(name = "NotificationCountView")
  public record Count(
      @Schema(description = "What the caller has not marked as read, 100 for that or more")
          long unread) {}

  @Schema(name = "NotificationSettingView")
  public record Setting(
      @Schema(description = "Whether the caller gets what happens by email, at the address of"
              + " their Google account")
          boolean email,
      @Schema(description = "Whether email is set up on this server") boolean emailAvailable) {}

  static Setting setting(NotificationRecords.Setting of) {
    return new Setting(of.email(), of.emailAvailable());
  }

  static Count count(NotificationRecords.Unread unread) {
    return new Count(unread.count());
  }

  static Notification notification(NotificationRecords.Notification of) {
    return new Notification(
        of.id(),
        of.kind().wire(),
        WireTimes.instant(of.at()),
        of.orderId(),
        of.orderNumber(),
        of.quoteId(),
        of.quoteNumber(),
        of.resellerId(),
        of.resellerName(),
        of.branchId(),
        of.unread());
  }
}
