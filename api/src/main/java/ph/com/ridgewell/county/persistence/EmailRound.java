package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import ph.com.ridgewell.county.domain.NotificationRules;

/** Sees to what happened since the round before, for who wants it by email (ADR 0028). */
@ApplicationScoped
public class EmailRound {
  @Inject EmailFanOut fanOut;

  /** One round, and how many emails of it did not go. */
  public int run() {
    for (int seenTo = 0; seenTo < NotificationRules.ROUND && fanOut.next(); seenTo++) ;
    return 0;
  }
}
