package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.ArrayDeque;
import ph.com.ridgewell.county.domain.SmsRules;
import ph.com.ridgewell.county.domain.SmsRules.State;
import ph.com.ridgewell.county.semaphore.SemaphoreClient;

/**
 * Sends the texts that are due (ADR 0028). It calls Semaphore, so it has no transaction and holds no
 * lock: {@link SmsOutbox} has the short ones.
 */
@ApplicationScoped
public class SmsRound {
  @Inject SmsOutbox outbox;
  @Inject SemaphoreClient semaphore;

  /**
   * One round, and how many texts of it are not known to have gone. The businesses take turns, a text
   * at a time, so that what one has waiting holds up no other's. One that is closed unsent takes no
   * place of one that is sent.
   */
  public int run() {
    int notSent = 0;
    int calls = 0;
    int seenTo = 0;
    var turns = new ArrayDeque<>(outbox.waiting());
    while (calls < SmsRules.ROUND
        && seenTo < SmsRules.SEEN_TO_A_ROUND
        && !turns.isEmpty()) {
      long tenant = turns.remove();
      var due = outbox.claim(tenant);
      if (due.isEmpty()) continue;
      seenTo++;
      turns.add(tenant);
      var text = due.get().text();
      if (text.isEmpty()) continue;
      calls++;
      if (!sent(due.get().id(), text.get())) notSent++;
    }
    return notSent;
  }

  private boolean sent(long id, SmsOutbox.Text text) {
    var outcome = semaphore.send(text.key(), text.senderName(), text.number(), text.words());
    outbox.record(id, outcome);
    return outcome.state() == State.SENT;
  }
}
