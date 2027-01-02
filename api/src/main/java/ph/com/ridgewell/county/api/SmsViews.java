package ph.com.ridgewell.county.api;

import org.eclipse.microprofile.openapi.annotations.media.Schema;
import ph.com.ridgewell.county.domain.SmsRecords;
import ph.com.ridgewell.county.domain.SmsRules;

/** The wire form of texts to resellers (ADR 0028). No view carries a key. */
public final class SmsViews {
  private SmsViews() {}

  @Schema(name = "SmsView", description = "The business's Semaphore account")
  public record Connection(
      @Schema(description = "False when this deployment cannot keep a key: nothing can be connected")
          boolean available,
      @Schema(description = "Whether texts can be sent: false also once the stored key was lost")
          boolean connected,
      @Schema(
              nullable = true,
              description = "Null for the account's own sender name, and when not connected")
          String senderName,
      @Schema(nullable = true, format = "date-time", description = "Null when not connected")
          String connectedAt) {}

  static Connection connection(SmsRecords.Connection c) {
    return new Connection(
        c.available(), c.connected(), c.senderName(), WireTimes.instant(c.connectedAt()));
  }

  @Schema(name = "SmsMessageView", description = "A text to a reseller, without its number or words")
  public record Message(
      long id,
      @Schema(enumeration = {"confirmed", "cancelled"}) String kind,
      @Schema(
              enumeration = {"waiting", "sent", "failed", "unknown", "not_sent"},
              description =
                  "Sent when Semaphore took it. Unknown when nobody can tell whether it did: it is"
                      + " not sent again")
          String state,
      @Schema(
              nullable = true,
              enumeration = {
                "switched_off",
                "blocked",
                "not_connected",
                "overtaken",
                "expired",
                "limit",
                "no_number",
                "refused_text"
              },
              description = "Null unless it was not sent")
          String reason,
      @Schema(format = "date-time", description = "When the order was confirmed or cancelled")
          String at,
      long orderId,
      long orderNumber,
      long resellerId,
      @Schema(description = "The name of the reseller now") String resellerName) {}

  static Message message(SmsRecords.Message m) {
    return new Message(
        m.id(),
        m.kind().wire(),
        state(m.state()),
        m.reason() == null ? null : m.reason().wire(),
        WireTimes.instant(m.at()),
        m.orderId(),
        m.orderNumber(),
        m.resellerId(),
        m.resellerName());
  }

  /** What became of a text, for its owner. One that was begun may or may not have gone. */
  private static String state(SmsRules.State state) {
    return switch (state) {
      case PENDING -> "waiting";
      case SENT -> "sent";
      case FAILED -> "failed";
      case SENDING, UNKNOWN -> "unknown";
      case SKIPPED -> "not_sent";
    };
  }
}
