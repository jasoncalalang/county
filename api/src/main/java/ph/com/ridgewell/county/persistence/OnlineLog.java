package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;

@ApplicationScoped
public class OnlineLog {
  void sealedAgain(int sealed, int notOpened) {
    throw new UnsupportedOperationException();
  }
}
