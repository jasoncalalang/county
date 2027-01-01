package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import ph.com.ridgewell.county.domain.NotificationRules;
import ph.com.ridgewell.county.mail.Mailbox;

/**
 * Sees to what happened since the round before, for who wants it by email (ADR 0028). It calls a
 * mail server, so it has no transaction and holds no lock: {@link EmailFanOut} and {@link
 * EmailOutbox} have the short ones.
 */
@ApplicationScoped
public class EmailRound {
  @Inject EmailFanOut fanOut;
  @Inject Mailbox mailbox;
  @Inject EmailOutbox outbox;

  /** One round, and how many emails of it did not go. */
  public int run() {
    for (int seenTo = 0; seenTo < NotificationRules.ROUND && fanOut.next(); seenTo++) ;
    if (!mailbox.available()) return 0;
    for (int taken = 0; taken < NotificationRules.ROUND; taken++) {
      var message = outbox.claim();
      if (message.isEmpty()) break;
      mailbox.send(message.get().to(), message.get().letter());
      outbox.sent(message.get().id());
    }
    return 0;
  }
}
