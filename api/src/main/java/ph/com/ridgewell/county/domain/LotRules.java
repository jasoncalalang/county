package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Lots of a variant (ADR 0025): what names one, when it is expired and which of them a delivery
 * takes. Today is the Manila date of the caller's one reading of the clock.
 */
public final class LotRules {
  private LotRules() {}

  /** What names a lot of a variant: a code off the pack, empty for none, and a date or null. */
  public record Identity(String code, LocalDate expiresOn) {}

  /** What there is of a lot; its date is null for none. */
  public record Lot(long id, LocalDate expiresOn, BigDecimal onHand) {}

  /** How much a delivery takes of a lot. */
  public record Taken(long lotId, BigDecimal quantity) {}

  /** The lots a delivery takes, in order, and the rest, which no lot covers. */
  public record Picked(List<Taken> lots, BigDecimal withoutLot) {}

  public static boolean expired(LocalDate expiresOn, LocalDate today) {
    throw new UnsupportedOperationException();
  }

  public static Identity identity(String code, LocalDate expiresOn, LocalDate today) {
    throw new UnsupportedOperationException();
  }

  public static Picked pick(List<Lot> lots, BigDecimal quantity, LocalDate today) {
    throw new UnsupportedOperationException();
  }
}
