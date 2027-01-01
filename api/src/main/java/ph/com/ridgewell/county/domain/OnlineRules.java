package ph.com.ridgewell.county.domain;

/** The rules of online payments that need no database and no provider (ADR 0027). */
public final class OnlineRules {
  private OnlineRules() {}

  /** Whether money moves: an account of PayMongo has keys of each kind. */
  public enum Mode implements Wire {
    TEST,
    LIVE
  }

  /** The mode of a secret key by its form, or the refusal of what is none. */
  public static Mode mode(Secret key) {
    throw new UnsupportedOperationException();
  }
}
