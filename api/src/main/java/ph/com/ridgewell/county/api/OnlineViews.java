package ph.com.ridgewell.county.api;

import java.math.BigDecimal;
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

  @Schema(name = "OnlineOfferView", description = "What can be paid online of an order")
  public record OnlineOffer(
      boolean offered,
      @Schema(nullable = true, description = "What the order owes; null when it is not offered")
          BigDecimal amount,
      @Schema(description = "With a test key: no money moves, and nothing is recorded")
          boolean test,
      @Schema(description = "Whether a payment was started and is not confirmed yet")
          boolean waiting) {}

  @Schema(name = "OrderOnlinePaymentView", description = "A payment that a reseller started")
  public record OrderSession(
      @Schema(
              enumeration = {"open", "test_paid"},
              description = "test_paid: with a test key, so no money moved and nothing is recorded")
          String state,
      BigDecimal amount,
      @Schema(format = "date-time") String startedAt) {}

  static OrderSession orderSession(OnlineRecords.OrderSession s) {
    return new OrderSession(s.state().wire(), s.amount(), WireTimes.instant(s.startedAt()));
  }

  @Schema(name = "CheckoutView")
  public record Checkout(
      @Schema(description = "PayMongo's page for this order: send the payer there")
          String checkoutUrl) {}

  static Checkout checkout(OnlineRecords.Checkout c) {
    return new Checkout(c.address());
  }

  static OnlineOffer offer(OnlineRecords.Offer o) {
    return new OnlineOffer(o.offered(), o.amount(), o.test(), o.waiting());
  }
}
