package ph.com.ridgewell.county.persistence;

import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.inject.Provider;

@ApplicationScoped
public class SecretRotation {
  @Inject Provider<SecretBox> box;

  public void atStart(StartupEvent start) {
    throw new UnsupportedOperationException();
  }
}
