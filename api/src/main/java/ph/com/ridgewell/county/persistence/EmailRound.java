package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;

/** Sees to what happened since the round before, for who wants it by email (ADR 0028). */
@ApplicationScoped
public class EmailRound {
  /** One round, and how many emails of it did not go. */
  public int run() {
    throw new UnsupportedOperationException();
  }
}
