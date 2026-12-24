package ph.com.ridgewell.county.domain;

/** The rules of a product's variants: how many there are, and what a label may be (ADR 0020). */
public final class VariantRules {
  private VariantRules() {}

  /** Most variants a product has, retired ones included. */
  public static final int MAX_PER_PRODUCT = 20;

  public static final int MAX_LABEL = 40;

  /** A label as it is stored. */
  public static String label(String submitted) {
    throw new UnsupportedOperationException();
  }

  /** Whether one of a product's this many variants may have this label. */
  public static boolean allows(String label, int variants) {
    throw new UnsupportedOperationException();
  }

  /** What a refusal calls a variant of a product. */
  public static String named(String productName, String label) {
    throw new UnsupportedOperationException();
  }
}
