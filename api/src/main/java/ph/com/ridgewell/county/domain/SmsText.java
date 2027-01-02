package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.time.LocalDate;

/** The words of a text to a reseller (ADR 0028). */
public final class SmsText {
  private SmsText() {}

  /** That the business confirmed an order. */
  public static String confirmed(
      String business, long orderNumber, LocalDate deliveryDate, BigDecimal total) {
    throw new UnsupportedOperationException();
  }

  /** That the business cancelled an order. */
  public static String cancelled(String business, long orderNumber) {
    throw new UnsupportedOperationException();
  }

  /** Whether a finished text may go. */
  public static boolean sendable(String text) {
    throw new UnsupportedOperationException();
  }
}
