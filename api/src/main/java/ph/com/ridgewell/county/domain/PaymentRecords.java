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

  /**
   * A payment as it was recorded and by whom, with what of it is for no order. An online one is of
   * the owner, on whose account it came, and nobody recorded it; its channel is null when PayMongo
   * named none.
   */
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
      Void voided,
      boolean online,
      String onlineChannel) {}

  /**
   * So much of a payment for an order, and whether it counts as paid there. Who put it there is
   * said of a use of credit alone, with a null role for a line written with its payment.
   */
  public record Allocation(
      long orderId,
      long orderNumber,
      BigDecimal amount,
      boolean counted,
      Instant at,
      String byName,
      Role byRole) {}

  /** The newest payments for an order, voided ones too, and whether there are older ones. */
  public record OrderPayments(List<Payment> newest, boolean more) {}

  /** What is paid of an order, what is still to be paid of it, and how much of it that is. */
  public record OrderMoney(BigDecimal paid, BigDecimal due, PaymentRules.State state) {
    /** Of an order that comes to this, once so much is paid of it; nothing is of a cancelled one. */
    public static OrderMoney of(BigDecimal total, BigDecimal paid, boolean cancelled) {
      BigDecimal kept = cancelled ? BigDecimal.ZERO : paid;
      return new OrderMoney(
          kept.setScale(2),
          PaymentRules.owes(total, kept, cancelled),
          PaymentRules.state(total, kept, cancelled));
    }

    /** That nothing is owed for the order; a cancelled one is never paid. */
    public boolean isPaid() {
      return state == PaymentRules.State.PAID;
    }
  }

  /** What a reseller owes on what was delivered to them, and what they paid that is for no order. */
  public record Account(BigDecimal owed, BigDecimal credit) {}

  /** What of a payment that stands is for no order, or for one that was cancelled. */
  public record Unapplied(long paymentId, BigDecimal amount) {}

  /** An order that owes something, whatever its status. */
  public record OpenOrder(
      long id,
      long number,
      LocalDate deliveryDate,
      OrderRules.Status status,
      BigDecimal total,
      BigDecimal amountPaid,
      BigDecimal amountDue) {}

  /** A reseller's account, with the first of the orders that owe, and whether there are more. */
  public record Receivable(
      long resellerId,
      BigDecimal owed,
      BigDecimal credit,
      List<OpenOrder> orders,
      boolean moreOrders) {}

  /** A delivered order as a statement of account lists it. */
  public record StatementOrder(
      long id,
      long number,
      LocalDate deliveryDate,
      BigDecimal total,
      boolean paid,
      BigDecimal amountPaid,
      BigDecimal amountDue) {}

  /** A payment as a statement of account lists it. */
  public record StatementPayment(
      LocalDate paidOn, PaymentRules.Method method, String reference, BigDecimal amount) {}

  /**
   * A reseller's statement of account for a period (plans PI8 and PI16): their delivered orders by
   * delivery date then number, what they come to and what is paid of them, what the reseller paid
   * in the period, and what they owe and have left over when the statement is made. It has no
   * number.
   */
  public record Statement(
      long resellerId,
      String resellerName,
      String resellerMobile,
      LocalDate from,
      LocalDate to,
      Instant generatedAt,
      List<StatementOrder> orders,
      BigDecimal delivered,
      BigDecimal paid,
      BigDecimal unpaid,
      List<StatementPayment> payments,
      BigDecimal owed,
      BigDecimal credit) {}

  /** That a payment was recorded by mistake, why, and who said so. */
  public record Void(String reason, Instant at, String byName) {}
}
