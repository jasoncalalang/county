package ph.com.ridgewell.county.domain;

import java.util.Optional;

/**
 * The rules of a business's branches (ADR 0024): how many there are, what one may be called and what
 * keeps it from closing. What is refused is an {@link IllegalArgumentException} with the text shown.
 */
public final class BranchRules {
  private BranchRules() {}

  public static final int NAME_MAX = 40;

  /** Most branches open at once. */
  public static final int MAX_OPEN = 10;

  /** Most branches a business has, closed ones included. */
  public static final int MAX_ALL = 20;

  /** What keeps a branch open, in the order the owner is told of it. */
  public enum CloseBlock {
    FIRST(""),
    RESELLERS(""),
    OPEN_ORDERS(""),
    PURCHASE_ORDERS(""),
    STOCK("");

    private final String sentence;

    CloseBlock(String sentence) {
      this.sentence = sentence;
    }

    /** What the owner is told. */
    public String sentence() {
      return sentence;
    }
  }

  /** A name as it is stored: trimmed. */
  public static String name(String submitted) {
    throw new UnsupportedOperationException();
  }

  /** The first thing that keeps a branch from closing, or nothing when it can. */
  public static Optional<CloseBlock> closeBlock(
      boolean first, long resellers, long openOrders, long purchaseOrders, long bucketsWithStock) {
    throw new UnsupportedOperationException();
  }
}
