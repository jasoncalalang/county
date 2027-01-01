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

  public void atStart(@Observes StartupEvent start) {
    if (!box.get().available()) return;
    int sealed = 0;
    int notOpened = 0;
    for (long tenantId : resealing.sealedUnderAnotherKey()) {
      var again = resealing.sealAgain(tenantId);
      sealed += again.sealed();
      notOpened += again.notOpened();
    }
    log.sealedAgain(sealed, notOpened);
  }
}
