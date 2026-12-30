package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Lots of a variant (ADR 0025): what names one, when it is expired and which of them a delivery
 * takes. Today is the Manila date of the caller's one reading of the clock.
 */
public final class LotRules {
  private LotRules() {}

  /** The most a lot's code may hold, in characters. */
  public static final int MAX_CODE = 40;

  /** The most lots of a variant that hold stock at once: what a delivery picks from. */
  public static final int MAX_WITH_STOCK = 50;

  /** How many days ahead the list of what expires soon may look. */
  public static final List<Integer> DAYS = List.of(7, 30, 60, 90);

  /** How far it looks when nothing is asked for. */
  public static final int DEFAULT_DAYS = 30;

  /** The message of a reason that does not bring goods in. */
  public static final String GOODS_IN = "Use received or returned";

  /** The message of a reason that does not write goods off. */
  public static final String WRITTEN_OFF = "Use damaged, spoiled, lost or own_use";

  /**
   * Spaces of every kind, controls and format characters before a code or after it. {@code strip()}
   * leaves the no-break and the zero-width ones, which would name a second lot (T15).
   */
  private static final Pattern UNSEEN_AROUND =
      Pattern.compile("^[\\p{Z}\\p{Cc}\\p{Cf}]+|[\\p{Z}\\p{Cc}\\p{Cf}]+$");

  private static final LocalDate EARLIEST = LocalDate.of(2000, 1, 1);
  private static final int YEARS_AHEAD = 10;

  /** By date, the undated last, and then the older lot. */
  private static final Comparator<Lot> FIRST_TO_EXPIRE =
      Comparator.comparing(Lot::expiresOn, Comparator.nullsLast(Comparator.naturalOrder()))
          .thenComparing(Lot::id);

  /** What names a lot of a variant: a code off the pack, empty for none, and a date or null. */
  public record Identity(String code, LocalDate expiresOn) {
    /** As it was typed, null for no code; what it may be is for {@link #identity}. */
    public static Identity typed(String code, LocalDate expiresOn) {
      return new Identity(
          code == null ? "" : UNSEEN_AROUND.matcher(code).replaceAll(""), expiresOn);
    }

    /** Whether both name one lot: the case of a code names no other. */
    public boolean sameAs(Identity other) {
      return code.equalsIgnoreCase(other.code) && Objects.equals(expiresOn, other.expiresOn);
    }

    /** Whether this names no lot at all. */
    public boolean isNone() {
      return code.isEmpty() && expiresOn == null;
    }
  }

  /** What there is of a lot; its date is null for none. */
  public record Lot(long id, LocalDate expiresOn, BigDecimal onHand) {}

  /** How much a delivery takes of a lot. */
  public record Taken(long lotId, BigDecimal quantity) {}

  /** The lots a delivery takes, in order, and the rest, which no lot covers. */
  public record Picked(List<Taken> lots, BigDecimal withoutLot) {}

  /** The day itself is still good, and a lot with no date never expires. Only this decides it. */
  public static boolean expired(LocalDate expiresOn, LocalDate today) {
    return expiresOn != null && expiresOn.isBefore(today);
  }

  /** How many days it is good after today, below 0 once expired; null for no date. */
  public static Integer daysLeft(LocalDate expiresOn, LocalDate today) {
    return expiresOn == null ? null : (int) ChronoUnit.DAYS.between(today, expiresOn);
  }

  /**
   * What names a lot, as it was typed off the pack. A date already past is taken: goods found
   * expired are recorded and then written off.
   */
  public static Identity identity(String code, LocalDate expiresOn, LocalDate today) {
    var typed = Identity.typed(code, expiresOn);
    if (typed.isNone())
      throw Refusal.field("code", "Give a lot code or an expiry date");
    if (typed.code().length() > MAX_CODE)
      throw Refusal.field("code", "Use at most " + MAX_CODE + " characters");
    if (expiresOn != null
        && (expiresOn.isBefore(EARLIEST) || expiresOn.isAfter(today.plusYears(YEARS_AHEAD))))
      throw Refusal.field("expiresOn", "Check the year");
    return typed;
  }

  /** Refuses to remove more of the goods in no lot than there is: the rest is in a lot. */
  public static void checkWithoutLot(BigDecimal there, BigDecimal quantity) {
    checkLeft(there, quantity, " without a lot: write off from its lot, or count");
  }

  /** Refuses to put more of the goods in no lot into one than there is. */
  public static void checkToSort(BigDecimal there, BigDecimal quantity) {
    checkLeft(there, quantity, " without a lot");
  }

  /** Refuses to remove more of a lot than there is: what is there is then wrong. */
  public static void checkInLot(BigDecimal there, BigDecimal quantity) {
    checkLeft(there, quantity, " in this lot: count it instead");
  }

  private static void checkLeft(BigDecimal there, BigDecimal quantity, String where) {
    if (quantity.compareTo(there) > 0)
      throw Refusal.field("quantity", StockRules.only(there) + where);
  }

  /** Takes a quantity from the lots that expire first, passing over the expired ones. */
  public static Picked pick(List<Lot> lots, BigDecimal quantity, LocalDate today) {
    List<Taken> taken = new ArrayList<>();
    BigDecimal left = quantity;
    for (var lot : lots.stream().sorted(FIRST_TO_EXPIRE).toList()) {
      if (left.signum() <= 0) break;
      if (lot.onHand().signum() <= 0 || expired(lot.expiresOn(), today)) continue;
      var part = left.min(lot.onHand());
      taken.add(new Taken(lot.id(), part));
      left = left.subtract(part);
    }
    return new Picked(taken, left);
  }
}
