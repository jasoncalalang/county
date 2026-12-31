package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.util.List;

/** What a transfer of goods from one branch to another may say (ADR 0024, Decision 6). */
public final class TransferRules {
  private TransferRules() {}

  /** Most lines of a transfer, whether they name a variant or a lot. */
  public static final int MAX_LINES = 50;

  /** What a line takes from: everything on hand, what is in no lot, or one lot. */
  public enum Bucket {
    ON_HAND,
    WITHOUT_LOT,
    LOT
  }

  /** Refuses no line, too many, and one that takes from what another line takes from. */
  public static void checkLines(List<Long> variants, List<Long> lots) {
    throw new UnsupportedOperationException();
  }

  /** What a line takes, as it was sent: never more than there is. */
  public static BigDecimal taken(
      BigDecimal quantity, boolean fractional, Bucket from, BigDecimal there) {
    throw new UnsupportedOperationException();
  }
}
