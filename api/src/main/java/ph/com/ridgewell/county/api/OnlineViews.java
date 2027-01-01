package ph.com.ridgewell.county.api;

import org.eclipse.microprofile.openapi.annotations.media.Schema;
import ph.com.ridgewell.county.domain.OnlineRecords;

/** The wire form of online payments (ADR 0027). No view carries a key or a signing secret. */
public final class OnlineViews {
  private OnlineViews() {}

  @Schema(name = "OnlinePaymentsView", description = "The business's PayMongo account")
  public record OnlinePayments(
      @Schema(description = "False when this deployment cannot keep a key: nothing can be connected")
          boolean available,
      @Schema(
              enumeration = {"none", "test", "live", "unreadable"},
              description =
                  "With a test key no money moves; unreadable: the stored key was lost, and the"
                      + " owner connects again")
          String state,
      @Schema(nullable = true, format = "date-time", description = "Null when there is none")
          String connectedAt) {}

  static OnlinePayments payments(OnlineRecords.Connection c) {
    return new OnlinePayments(
        c.available(), c.state().wire(), WireTimes.instant(c.connectedAt()));
  }
}
