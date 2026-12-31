package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** What a payment may say, and what it leaves of an order (ADR 0026). */
public final class PaymentRules {
  private PaymentRules() {}

  /** How the money came. */
  public enum Method implements Wire {
    CASH,
    GCASH,
    MAYA,
    BANK_TRANSFER,
    CHEQUE,
    OTHER
  }

  /** How much of an order is paid. */
  public enum State implements Wire {
    UNPAID,
    PART_PAID,
    PAID
  }

  public static BigDecimal amount(BigDecimal typed) {
    throw new UnsupportedOperationException();
  }

  public static String reference(String typed) {
    throw new UnsupportedOperationException();
  }

  public static String note(String typed) {
    throw new UnsupportedOperationException();
  }

  public static String reason(String typed) {
    throw new UnsupportedOperationException();
  }

  public static LocalDate paidOn(LocalDate day, LocalDate today) {
    throw new UnsupportedOperationException();
  }

  public static List<PaymentRecords.Line> split(
      BigDecimal amount, List<PaymentRecords.Line> lines) {
    throw new UnsupportedOperationException();
  }

  public static State state(BigDecimal total, BigDecimal paid, boolean cancelled) {
    throw new UnsupportedOperationException();
  }

  public static BigDecimal owes(BigDecimal total, BigDecimal paid, boolean cancelled) {
    throw new UnsupportedOperationException();
  }
}
