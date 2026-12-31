package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Money that came from a reseller, and what of it is for which order (ADR 0026). */
public final class PaymentRecords {
  private PaymentRecords() {}

  /** A payment to record. What the split leaves over is the reseller's credit. */
  public record Draft(
      BigDecimal amount,
      PaymentRules.Method method,
      String reference,
      String note,
      LocalDate paidOn,
      UUID idempotencyKey,
      List<Line> split) {}

  /** So much of a payment for an order. */
  public record Line(long orderId, BigDecimal amount) {}

  /** A payment as it was recorded and by whom, with what of it is for no order. */
  public record Payment(
      long id,
      long resellerId,
      BigDecimal amount,
      PaymentRules.Method method,
      String reference,
      String note,
      LocalDate paidOn,
      Instant recordedAt,
      String recordedByName,
      Role recordedByRole,
      BigDecimal unapplied,
      List<Allocation> allocations,
      Void voided) {}

  /** So much of a payment for an order, and whether it counts as paid there. */
  public record Allocation(
      long orderId, long orderNumber, BigDecimal amount, boolean counted, Instant at) {}

  /** That a payment was recorded by mistake, why, and who said so. */
  public record Void(String reason, Instant at, String byName) {}
}
