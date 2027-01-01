package ph.com.ridgewell.county.persistence;

import java.util.Optional;
import ph.com.ridgewell.county.domain.Secret;

/** Seals the secrets of a tenant before they are stored, under a key of the deployment. */
public class SecretBox {
  /** What a sealed value is for. */
  public enum Purpose {
    KEY,
    WEBHOOK
  }

  /** Where a sealed value belongs: it opens nowhere else. */
  public record Place(long tenantId, String hook, Purpose purpose) {}

  SecretBox(Optional<String> current, Optional<String> previous) {}

  public boolean available() {
    throw new UnsupportedOperationException();
  }

  public String seal(Secret secret, Place place) {
    throw new UnsupportedOperationException();
  }

  public Optional<Secret> open(String sealed, Place place) {
    throw new UnsupportedOperationException();
  }
}
