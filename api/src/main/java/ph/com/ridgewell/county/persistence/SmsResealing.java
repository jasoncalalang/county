package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import java.util.List;
import ph.com.ridgewell.county.persistence.SecretResealing.SealedAgain;

/** What {@link SecretResealing} does, for the keys of Semaphore accounts. */
@ApplicationScoped
public class SmsResealing {
  @Inject SecretBox box;

  /** The businesses whose account has a key that the current sealing key did not seal. */
  @Transactional
  List<Long> sealedUnderAnotherKey() {
    return SmsConnection.<SmsConnection>list("endedAt IS NULL").stream()
        .filter(this::isOfAnotherKey)
        .map(stored -> stored.tenantId)
        .toList();
  }

  /** Seals the key again under the current one, or leaves it as it is when it does not open. */
  @Transactional
  SealedAgain sealAgain(long tenantId) {
    Business.findById(tenantId, LockModeType.PESSIMISTIC_WRITE);
    return SmsConnection.current(tenantId)
        .filter(this::isOfAnotherKey)
        .map(this::sealedAgain)
        .orElse(SealedAgain.NONE);
  }

  private SealedAgain sealedAgain(SmsConnection stored) {
    var key = box.open(stored.keySealed, stored.place());
    if (key.isEmpty()) return new SealedAgain(0, 1);
    stored.keySealed = box.seal(key.get(), stored.place());
    return new SealedAgain(1, 0);
  }

  private boolean isOfAnotherKey(SmsConnection stored) {
    return !box.isCurrent(stored.keySealed);
  }
}
