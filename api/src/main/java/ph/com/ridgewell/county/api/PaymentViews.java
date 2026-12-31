package ph.com.ridgewell.county.api;

import java.math.BigDecimal;
import java.util.List;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import ph.com.ridgewell.county.domain.PaymentRecords;

/** The wire form of what resellers paid (ADR 0026). */
public final class PaymentViews {
  private PaymentViews() {}

  @Schema(name = "PaymentView", description = "Money that came from a reseller")
  public record Payment(
      long id,
      long resellerId,
      BigDecimal amount,
      @Schema(enumeration = {"cash", "gcash", "maya", "bank_transfer", "cheque", "other"})
          String method,
      @Schema(description = "What the money can be found by; empty for none") String reference,
      @Schema(description = "Empty for none") String note,
      @Schema(format = "date", description = "The day the money came") String paidOn,
      @Schema(format = "date-time") String recordedAt,
      @Schema(nullable = true, description = "The name now of who recorded it")
          String recordedByName,
      @Schema(enumeration = {"owner", "staff"}) String recordedByRole,
      @Schema(description = "What of it is for no order that counts it: the reseller's credit")
          BigDecimal unapplied,
      List<Allocation> allocations,
      @Schema(nullable = true, description = "Null unless it was voided") Void voided) {}

  @Schema(name = "PaymentAllocationView", description = "So much of a payment for an order")
  public record Allocation(
      long orderId,
      long orderNumber,
      BigDecimal amount,
      @Schema(description = "False once the payment is voided or the order cancelled")
          boolean counted,
      @Schema(format = "date-time") String at) {}

  @Schema(name = "PaymentVoidView", description = "That a payment was recorded by mistake")
  public record Void(
      String reason,
      @Schema(format = "date-time") String at,
      @Schema(nullable = true, description = "The name now of who voided it") String byName) {}

  static Payment payment(PaymentRecords.Payment p) {
    return new Payment(
        p.id(),
        p.resellerId(),
        p.amount(),
        p.method().wire(),
        p.reference(),
        p.note(),
        p.paidOn().toString(),
        WireTimes.instant(p.recordedAt()),
        p.recordedByName(),
        p.recordedByRole().wire(),
        p.unapplied(),
        p.allocations().stream().map(PaymentViews::allocation).toList(),
        null);
  }

  private static Allocation allocation(PaymentRecords.Allocation a) {
    return new Allocation(
        a.orderId(), a.orderNumber(), a.amount(), a.counted(), WireTimes.instant(a.at()));
  }
}
