package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;

/** Payments and what is owed (ADR 0026), between the services and the API. */
public final class PaymentRecords {
  private PaymentRecords() {}

  /** So much of a payment for an order. */
  public record Line(long orderId, BigDecimal amount) {}
}
