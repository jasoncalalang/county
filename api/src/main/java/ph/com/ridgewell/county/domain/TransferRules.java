package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** What a transfer of goods from one branch to another may say (ADR 0024, Decision 6). */
public final class TransferRules {
  private TransferRules() {}

  /** Most lines of a transfer, whether they name a variant or a lot. */
  public static final int MAX_LINES = 50;

  /** What a line takes from: everything on hand, what is in no lot, or one lot. */
  public enum Bucket {
    ON_HAND(" on hand: count the stock instead"),
    WITHOUT_LOT(" without a lot: move its lots, or count"),
    LOT(" in this lot: count it instead");

    private final String where;

    Bucket(String where) {
      this.where = where;
    }
  }

  /** Refuses a transfer to the branch it is from. */
  public static void checkBranches(long from, long to) {
    if (from == to) throw Refusal.field("toBranchId", "Choose another branch");
  }

  /** Refuses no line, too many, and one that takes from what another line takes from. */
  public static void checkLines(List<Long> variants, List<Long> lots) {
    int lines = variants.size() + lots.size();
    if (lines == 0) throw Refusal.field("lines", "Add at least one line");
    if (lines > MAX_LINES)
      throw Refusal.field("lines", "Use at most " + MAX_LINES + " lines");
    checkOnce(variants, "lines[%d].variantId", "This item is already on another line");
    checkOnce(lots, "lotLines[%d].lotId", "This lot is already on another line");
  }

  private static void checkOnce(List<Long> ids, String field, String message) {
    Set<Long> named = new HashSet<>();
    for (int i = 0; i < ids.size(); i++)
      if (!named.add(ids.get(i))) throw Refusal.field(field.formatted(i), message);
  }

  /** What a line takes, as it was sent: never more than there is. */
  public static BigDecimal taken(
      BigDecimal quantity, boolean fractional, Bucket from, BigDecimal there) {
    var taken = StockRules.quantity(quantity, fractional);
    if (taken.compareTo(there) > 0)
      throw new IllegalArgumentException(StockRules.only(there) + from.where);
    return taken;
  }
}
