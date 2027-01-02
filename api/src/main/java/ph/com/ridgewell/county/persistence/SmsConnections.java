package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.domain.SmsRecords;
import ph.com.ridgewell.county.domain.SmsRules;
import ph.com.ridgewell.county.semaphore.SemaphoreClient;
import ph.com.ridgewell.county.semaphore.SemaphoreFailure;

/**
 * The owner's Semaphore account (ADR 0028). It calls Semaphore, so it has no transaction of its own
 * and holds no lock: {@link SmsConnectionStore} has each short one.
 */
@ApplicationScoped
public class SmsConnections {
  @Inject SecretBox box;
  @Inject SemaphoreClient semaphore;
  @Inject SmsConnectionStore store;
  @Inject Tenants tenants;

  public SmsRecords.Connection status(String subject) {
    return store.status(tenants.caller(subject));
  }

  /**
   * Has Semaphore say that it knows the key, then keeps it in the place of the account before. The
   * same key again is asked for again: an owner may be told so whether it still works.
   */
  public SmsRecords.Connection connect(String subject, Secret key, String senderName) {
    Refusal.within("apiKey", () -> SmsRules.key(key));
    Refusal.within("senderName", () -> SmsRules.senderName(senderName));
    if (!box.available()) throw Refusal.unavailable("Text messages are not set up on this server");
    var caller = tenants.caller(subject);
    known(key);
    return store.connected(caller, new SmsConnectionStore.Account(key, senderName));
  }

  /** Ends the account there is, if any. Semaphore is told nothing: the key goes on working there. */
  public SmsRecords.Connection disconnect(String subject) {
    return store.disconnected(tenants.caller(subject));
  }

  private void known(Secret key) {
    try {
      semaphore.account(key);
    } catch (SemaphoreFailure e) {
      throw switch (e.kind()) {
        case KEY_REFUSED -> Refusal.field("apiKey", "Semaphore did not accept this key");
        case UNAVAILABLE ->
            Refusal.unavailable(
                "Semaphore could not confirm this key. Nothing was changed. Try again.");
      };
    }
  }
}
