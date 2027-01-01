package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import org.jboss.logging.Logger;
import ph.com.ridgewell.county.paymongo.ProviderFailure;

/**
 * What online payments tell whoever runs the deployment, and the only log county writes. Each method
 * writes one constant line and takes only numbers and enums: never a text, a {@code Secret}, a body
 * or an exception, so nothing private can get into one. NoLoggingTest holds both.
 */
@ApplicationScoped
public class OnlineLog {
  private static final Logger LOG = Logger.getLogger(OnlineLog.class);

  /** After a start: when it says 0 were sealed again, no value needs the previous key. */
  void sealedAgain(int sealed, int notOpened) {
    LOG.infof(
        "Online payments: %d stored secrets were sealed again under the current key, %d did not open",
        sealed, notOpened);
  }

  /** What PayMongo answered for a session of county's that a person has to look into. */
  void session(ProviderFailure.Kind answer, long id) {
    LOG.warnf("Online payments: session %d, PayMongo's answer was %s", id, answer);
  }
}
