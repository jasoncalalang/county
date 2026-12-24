package ph.com.ridgewell.county.domain;

import java.util.regex.Pattern;

/** The rules of a product's variants: how many there are, and what a label may be (ADR 0020). */
public final class VariantRules {
  private VariantRules() {}

  /** Most variants a product has, retired ones included. */
  public static final int MAX_PER_PRODUCT = 20;

  public static final int MAX_LABEL = 40;

  /** Spaces of every kind, controls, and format characters such as the zero-width space. */
  private static final Pattern UNSEEN = Pattern.compile("[\\p{Z}\\p{Cc}\\p{Cf}]*");

  /** A label as it is stored: trimmed, and empty when there is nothing in it to see. */
  public static String label(String submitted) {
    return UNSEEN.matcher(submitted).matches() ? "" : submitted.trim();
  }

  /** Whether one of a product's this many variants may have this label. */
  public static boolean allows(String label, int variants) {
    return !label.isEmpty() || variants == 1;
  }

  /** What a refusal calls a variant of a product. */
  public static String named(String productName, String label) {
    return label.isEmpty() ? productName : productName + " " + label;
  }
}
