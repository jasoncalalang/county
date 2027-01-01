package ph.com.ridgewell.county.api;

import static ph.com.ridgewell.county.domain.Refusal.within;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import ph.com.ridgewell.county.domain.PaymentRecords;
import ph.com.ridgewell.county.domain.PaymentRules;
import ph.com.ridgewell.county.domain.Wire;

/** What a member sends of a payment (ADR 0026). {@link PaymentRules} has the bounds. */
public final class PaymentInputs {
  private PaymentInputs() {}

  private static final String AMOUNT = "Enter an amount";
  private static final String REASON = "Enter a reason";
  private static final String METHOD = "Use cash, gcash, maya, bank_transfer, cheque or other";

  /**
   * Money that came. Who records it, and when, are the server's to say. The service has the bounds
   * of the day: they are counted from the day it is once the reseller is held.
   */
  public record Payment(
      @NotNull(message = AMOUNT) BigDecimal amount,
      @NotNull(message = METHOD)
          @Schema(enumeration = {"cash", "gcash", "maya", "bank_transfer", "cheque", "other"})
          String method,
      @Schema(
              nullable = true,
              maxLength = PaymentRules.REFERENCE_MAX,
              description = "What the money can be found by; empty for none")
          @Storable
          String reference,
      @Schema(
              nullable = true,
              maxLength = PaymentRules.NOTE_MAX,
              description = "Empty for none")
          @Storable
          String note,
      @NotNull(message = "Enter a day")
          @Schema(
              implementation = String.class,
              format = "date",
              description = "The day the money came, in Manila: today or one of the 365 before")
          @JsonDeserialize(using = DayDeserializer.class)
          LocalDate paidOn,
      @NotNull UUID idempotencyKey,
      @NotNull
          @Schema(
              maxItems = PaymentRules.SPLIT_MAX,
              description = "What of it is for which order; what is left over is credit")
          List<@NotNull @Valid PaymentLine> allocations) {
    PaymentRecords.Draft toDraft() {
      BigDecimal kept = within("amount", () -> PaymentRules.amount(amount));
      return new PaymentRecords.Draft(
          kept,
          Wire.exact(PaymentRules.Method.class, method)
              .orElseThrow(() -> Problem.field("method", METHOD)),
          within("reference", () -> PaymentRules.reference(reference)),
          within("note", () -> PaymentRules.note(note)),
          paidOn,
          idempotencyKey,
          PaymentRules.split(kept, allocations.stream().map(PaymentLine::toLine).toList()));
    }
  }

  /** Why a payment is voided: the owner's to read later, and shown wherever the payment is. */
  public record Void(
      @NotNull(message = REASON)
          @Schema(maxLength = PaymentRules.REASON_MAX)
          @Storable
          String reason) {
    String toReason() {
      return within("reason", () -> PaymentRules.reason(reason));
    }
  }

  /** That the credit of an order's reseller goes on it: the server works out how much. */
  public record UseOfCredit(@NotNull UUID idempotencyKey) {}

  /** So much of a payment for an order of the reseller. */
  public record PaymentLine(
      @NotNull @Positive @JsonDeserialize(using = BranchInputs.Id.class) Long orderId,
      @NotNull(message = AMOUNT) BigDecimal amount) {
    PaymentRecords.Line toLine() {
      return new PaymentRecords.Line(orderId, amount);
    }
  }
}
