package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;

/** Makes the texts that are to go (ADR 0028). */
@ApplicationScoped
public class SmsQueue {
  public void confirmed(SalesOrder order) {
    throw new UnsupportedOperationException();
  }

  public void cancelled(SalesOrder order) {
    throw new UnsupportedOperationException();
  }
}
