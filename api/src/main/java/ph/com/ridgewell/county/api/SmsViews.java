package ph.com.ridgewell.county.api;

import org.eclipse.microprofile.openapi.annotations.media.Schema;
import ph.com.ridgewell.county.domain.SmsRecords;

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
}
