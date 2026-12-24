package ph.com.ridgewell.county.domain;

/** What a file import creates. */
public enum ImportKind implements Wire {
  PRODUCTS,
  RESELLERS;

  @Override
  public String wire() {
    throw new UnsupportedOperationException("not implemented");
  }
}
