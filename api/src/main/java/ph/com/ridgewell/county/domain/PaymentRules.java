package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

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

  /** The most characters a reference, a note and the reason of a void may hold. */
  public static final int REFERENCE_MAX = 60;

  public static final int NOTE_MAX = 200;
  public static final int REASON_MAX = 200;

  /** The most orders one payment may cover. */
  public static final int SPLIT_MAX = 50;

  /** The most orders that owe one answer names. */
  public static final int OPEN_ORDERS_MAX = 200;

  /** The most of its payments an opened order lists: its reseller's list has them all. */
  public static final int ORDER_PAYMENTS_MAX = 50;

  /** How many days back a payment may be dated. */
  public static final int BACK_DAYS = 365;

  /**
   * An amount as it is stored, with two decimals; one with more is refused, not rounded. The bounds
   * come first, on the parsed decimal: an exponent such as 1e400 is never expanded.
   */
  public static BigDecimal amount(BigDecimal typed) {
    if (typed == null) throw new IllegalArgumentException("Enter an amount");
    if (typed.signum() <= 0) throw new IllegalArgumentException("Use an amount above 0");
    if (typed.compareTo(Money.MAXIMUM) > 0)
      throw new IllegalArgumentException("Use at most " + Money.MAXIMUM.toPlainString());
    if (typed.stripTrailingZeros().scale() > 2)
      throw new IllegalArgumentException("Use up to 2 decimal places");
    return Money.price(typed);
  }

  /** What the money can be found by, as it is kept: empty for none, in no checked format. */
  public static String reference(String typed) {
    return kept(typed, REFERENCE_MAX);
  }

  /** A note as it is kept: empty for none. */
  public static String note(String typed) {
    return kept(typed, NOTE_MAX);
  }

  /** Why a payment is voided: never left out. */
  public static String reason(String typed) {
    String reason = kept(typed, REASON_MAX);
    if (reason.isEmpty()) throw new IllegalArgumentException("Enter a reason");
    return reason;
  }

  private static String kept(String typed, int most) {
    String kept = typed == null ? "" : typed.strip();
    if (kept.length() > most)
      throw new IllegalArgumentException("Use at most " + most + " characters");
    return kept;
  }

  /** The day the money came: today or one of the {@link #BACK_DAYS} days before. */
  public static LocalDate paidOn(LocalDate day, LocalDate today) {
    if (day.isAfter(today)) throw new IllegalArgumentException("Use today or an earlier day");
    if (day.isBefore(today.minusDays(BACK_DAYS)))
      throw new IllegalArgumentException("Use a day of the last " + BACK_DAYS);
    return day;
  }

  /**
   * What a payment is for: at most {@link #SPLIT_MAX} orders, once each, for no more than the
   * payment in all. What is left over is credit.
   */
  public static List<PaymentRecords.Line> split(
      BigDecimal amount, List<PaymentRecords.Line> lines) {
    if (lines.size() > SPLIT_MAX)
      throw Refusal.field("allocations", "Use at most " + SPLIT_MAX + " orders");
    Set<Long> orders = new HashSet<>();
    List<PaymentRecords.Line> split = new ArrayList<>();
    BigDecimal sum = BigDecimal.ZERO;
    for (int i = 0; i < lines.size(); i++) {
      var line = lines.get(i);
      String at = "allocations[" + i + "]";
      if (!orders.add(line.orderId()))
        throw Refusal.field(at + ".orderId", "This order is already on another line");
      BigDecimal part = Refusal.within(at + ".amount", () -> amount(line.amount()));
      split.add(new PaymentRecords.Line(line.orderId(), part));
      sum = sum.add(part);
    }
    if (sum.compareTo(amount) > 0)
      throw Refusal.field("allocations", "The lines come to more than the payment");
    return split;
  }

  /** How much of an order is paid; nothing of a cancelled one is. */
  public static State state(BigDecimal total, BigDecimal paid, boolean cancelled) {
    if (cancelled) return State.UNPAID;
    if (owes(total, paid, cancelled).signum() == 0) return State.PAID;
    return paid.signum() == 0 ? State.UNPAID : State.PART_PAID;
  }

  /** What is still to be paid of an order: nothing of a cancelled one. */
  public static BigDecimal owes(BigDecimal total, BigDecimal paid, boolean cancelled) {
    return cancelled ? BigDecimal.ZERO.setScale(2) : total.subtract(paid);
  }
}
