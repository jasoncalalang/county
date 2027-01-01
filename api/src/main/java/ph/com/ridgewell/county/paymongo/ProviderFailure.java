package ph.com.ridgewell.county.paymongo;

/**
 * PayMongo did not do what it was asked. It says of what kind that is and nothing else: no cause and
 * no word of PayMongo's answer, which could repeat the key or name a payer.
 */
public final class ProviderFailure extends RuntimeException {
  public enum Kind {
    /** PayMongo does not know the key, or no longer does. */
    KEY_REJECTED,
    /** PayMongo does not know what was named. */
    UNKNOWN,
    /** PayMongo will not do it as it was asked. */
    REFUSED,
    /** No answer in time, or none that could be used. */
    UNAVAILABLE
  }

  private final Kind kind;

  public ProviderFailure(Kind kind) {
    super("PayMongo: " + kind);
    this.kind = kind;
  }

  public Kind kind() {
    return kind;
  }
}
