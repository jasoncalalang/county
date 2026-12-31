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

  /** What is said of whatever a closed branch no longer takes. */
  public static final String CLOSED = "This branch is closed";

  /** What keeps a branch open, in the order the owner is told of it. */
  public enum CloseBlock {
    FIRST("The first branch is always open"),
    RESELLERS("This branch still has resellers: move them to another branch first"),
    OPEN_ORDERS("This branch still has open orders: deliver or cancel them first"),
    PURCHASE_ORDERS("This branch still has open purchase orders: close or cancel them first"),
    STOCK("This branch still has stock: bring every count and every lot to 0 first");

    private final String sentence;

    CloseBlock(String sentence) {
      this.sentence = sentence;
    }

    /** What the owner is told. */
    public String sentence() {
      return sentence;
    }
  }

  /** A name as it is stored: trimmed, with something in it to see. */
  public static String name(String submitted) {
    String name = VariantRules.label(submitted);
    if (name.isEmpty()) throw new IllegalArgumentException("Enter a name");
    if (name.length() > NAME_MAX)
      throw new IllegalArgumentException("Use at most " + NAME_MAX + " characters");
    return name;
  }

  /** The first thing that keeps a branch from closing, or nothing when it can. */
  public static Optional<CloseBlock> closeBlock(
      boolean first, long resellers, long openOrders, long purchaseOrders, long bucketsWithStock) {
    if (first) return Optional.of(CloseBlock.FIRST);
    if (resellers > 0) return Optional.of(CloseBlock.RESELLERS);
    if (openOrders > 0) return Optional.of(CloseBlock.OPEN_ORDERS);
    if (purchaseOrders > 0) return Optional.of(CloseBlock.PURCHASE_ORDERS);
    return bucketsWithStock > 0 ? Optional.of(CloseBlock.STOCK) : Optional.empty();
  }
}
