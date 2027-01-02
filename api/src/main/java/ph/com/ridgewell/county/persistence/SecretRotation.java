package ph.com.ridgewell.county.persistence;

import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.inject.Provider;

/**
 * What a start does with the sealing key. It builds the box, so that a key that is none fails the
 * start and not the first owner who connects. Then it seals again, under the current key, what
 * another one sealed, one business at a time, and logs how many: the previous key may go once a
 * start says 0.
 */
@ApplicationScoped
public class SecretRotation {
  @Inject Provider<SecretBox> box;
  @Inject OnlineLog log;
  @Inject SecretResealing resealing;
  @Inject SmsResealing texts;

  public void atStart(@Observes StartupEvent start) {
    if (!box.get().available()) return;
    var all = SecretResealing.SealedAgain.NONE;
    for (long tenantId : resealing.sealedUnderAnotherKey())
      all = all.and(resealing.sealAgain(tenantId));
    for (long tenantId : texts.sealedUnderAnotherKey()) all = all.and(texts.sealAgain(tenantId));
    log.sealedAgain(all.sealed(), all.notOpened());
  }
}
