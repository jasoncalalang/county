package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.domain.SmsRecords;

/** The owner's Semaphore account (ADR 0028). */
@ApplicationScoped
public class SmsConnections {
  public SmsRecords.Connection status(String subject) {
    throw new UnsupportedOperationException();
  }

  public SmsRecords.Connection connect(String subject, Secret key, String senderName) {
    throw new UnsupportedOperationException();
  }
}
