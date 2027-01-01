package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;

/** What sends the messages, on no request (ADR 0028). */
@ApplicationScoped
public class DispatchTimer {
  /** One round, and a line in the log if it did not go well. */
  public void tick() {
    throw new UnsupportedOperationException();
  }
}
