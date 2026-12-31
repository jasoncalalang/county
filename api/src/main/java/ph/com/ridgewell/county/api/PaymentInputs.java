package ph.com.ridgewell.county.api;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import ph.com.ridgewell.county.domain.Money;
import ph.com.ridgewell.county.domain.PaymentRecords;
import ph.com.ridgewell.county.domain.PaymentRules;
import ph.com.ridgewell.county.domain.Wire;

/** What a member sends of a payment (ADR 0026). */
public final class PaymentInputs {
  private PaymentInputs() {}

  /** Money that came. Who records it, and when, are the server's to say. */
  public record Payment(
      BigDecimal amount,
      @Schema(enumeration = {"cash", "gcash", "maya", "bank_transfer", "cheque", "other"})
          String method,
      @Schema(description = "What the money can be found by; empty for none") String reference,
      @Schema(description = "Empty for none") String note,
      @Schema(
              implementation = String.class,
              format = "date",
              description = "The day the money came, in Manila")
          @JsonDeserialize(using = DayDeserializer.class)
          LocalDate paidOn,
      UUID idempotencyKey,
      @Schema(description = "What of it is for which order; what is left over is credit")
          List<PaymentLine> allocations) {
    PaymentRecords.Draft toDraft() {
      return new PaymentRecords.Draft(
          Money.price(amount),
          Wire.exact(PaymentRules.Method.class, method).orElseThrow(),
          reference,
          note,
          paidOn,
          idempotencyKey,
          allocations.stream().map(PaymentLine::toLine).toList());
    }
  }

  /** So much of a payment for an order of the reseller. */
  public record PaymentLine(Long orderId, BigDecimal amount) {
    PaymentRecords.Line toLine() {
      return new PaymentRecords.Line(orderId, Money.price(amount));
    }
  }
}
