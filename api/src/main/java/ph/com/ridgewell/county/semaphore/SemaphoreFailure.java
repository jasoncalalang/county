package ph.com.ridgewell.county.semaphore;

/**
 * Semaphore did not accept a key. It says of what kind that is and nothing else: no cause, no address
 * and no word of Semaphore's answer, because the key is in the one and may be in the others.
 */
public final class SemaphoreFailure extends RuntimeException {
  public enum Kind {
    /** Semaphore knows no account of this key. */
    KEY_REFUSED,
    /** No answer in time, or none that says so or otherwise. */
    UNAVAILABLE
  }

  private final Kind kind;

  SemaphoreFailure(Kind kind) {
    super("Semaphore: " + kind);
    this.kind = kind;
  }

  public Kind kind() {
    return kind;
  }
}
