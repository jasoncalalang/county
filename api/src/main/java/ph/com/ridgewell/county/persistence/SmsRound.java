package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import ph.com.ridgewell.county.semaphore.SemaphoreClient;

/**
 * Sends the texts that are due (ADR 0028). It calls Semaphore, so it has no transaction and holds no
 * lock: {@link SmsOutbox} has the short ones.
 */
@ApplicationScoped
public class SmsRound {
  @Inject SmsOutbox outbox;
  @Inject SemaphoreClient semaphore;

  /** One round, and how many texts of it are not known to have gone. */
  public int run() {
    for (var due = outbox.claim(); due.isPresent(); due = outbox.claim()) {
      long id = due.get().id();
      due.get().text().ifPresent(text -> send(id, text));
    }
    return 0;
  }

  private void send(long id, SmsOutbox.Text text) {
    var outcome = semaphore.send(text.key(), text.senderName(), text.number(), text.words());
    outbox.sent(id, outcome.ref());
  }
}
