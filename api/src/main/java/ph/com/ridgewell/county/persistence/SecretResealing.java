package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import java.util.List;
import ph.com.ridgewell.county.persistence.SecretBox.Purpose;

/** The short transactions of {@link SecretRotation}, each under the one business it writes. */
@ApplicationScoped
public class SecretResealing {
  @Inject SecretBox box;

  /** How many values of a business were sealed again, and how many no key opens. */
  record SealedAgain(int sealed, int notOpened) {
    static final SealedAgain NONE = new SealedAgain(0, 0);

    SealedAgain and(SealedAgain other) {
      return new SealedAgain(sealed + other.sealed, notOpened + other.notOpened);
    }
  }

  /** The businesses with a value that the current key did not seal. */
  @Transactional
  List<Long> sealedUnderAnotherKey() {
    return PaymentConnection.<PaymentConnection>listAll().stream()
        .filter(
            stored ->
                PaymentConnection.SECRETS.stream().anyMatch(each -> isOfAnotherKey(stored, each)))
        .map(stored -> stored.tenantId)
        .distinct()
        .toList();
  }

  /** Seals what another key sealed under the current one, and leaves what does not open as it is. */
  @Transactional
  SealedAgain sealAgain(long tenantId) {
    Business.findById(tenantId, LockModeType.PESSIMISTIC_WRITE);
    int sealed = 0;
    int notOpened = 0;
    for (var stored : PaymentConnection.all(tenantId))
      for (var purpose : PaymentConnection.SECRETS) {
        if (!isOfAnotherKey(stored, purpose)) continue;
        var place = stored.place(purpose);
        var secret = box.open(stored.sealed(purpose), place);
        if (secret.isPresent()) {
          stored.sealed(purpose, box.seal(secret.get(), place));
          sealed++;
        } else notOpened++;
      }
    return new SealedAgain(sealed, notOpened);
  }

  private boolean isOfAnotherKey(PaymentConnection stored, Purpose purpose) {
    String value = stored.sealed(purpose);
    return value != null && !box.isCurrent(value);
  }
}
