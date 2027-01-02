package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import org.jboss.logging.Logger;
import ph.com.ridgewell.county.domain.OnlineRecords;
import ph.com.ridgewell.county.paymongo.PayMongoJson;
import ph.com.ridgewell.county.paymongo.ProviderFailure;

/**
 * What online payments tell whoever runs the deployment. {@link DispatchLog} is the only other log
 * that county writes. Each method
 * writes one constant line and takes only numbers and enums: never a text, a {@code Secret}, a body
 * or an exception, so nothing private can get into one. NoLoggingTest holds both.
 */
@ApplicationScoped
public class OnlineLog {
  private static final Logger LOG = Logger.getLogger(OnlineLog.class);

  /**
   * After a start: when it says 0 were sealed again, no value needs the previous key. The keys of
   * Semaphore accounts are among them, so this one line is not of online payments alone.
   */
  void sealedAgain(int sealed, int notOpened) {
    LOG.infof(
        "Sealing key: %d stored secrets were sealed again under the current key, %d did not open",
        sealed, notOpened);
  }

  /** What PayMongo answered for a session of county's that a person has to look into. */
  void session(ProviderFailure.Kind answer, long id) {
    LOG.warnf("Online payments: session %d, PayMongo's answer was %s", id, answer);
  }

  /** What PayMongo said of a session of county's, in an event or when asked, and is of no use. */
  void session(OnlineRecords.Kind told, long id) {
    LOG.warnf("Online payments: session %d, what PayMongo tells of it was %s", id, told);
  }

  /** An event for a connection that county cannot say more of. */
  void connection(PayMongoJson.Topic topic, long id) {
    LOG.warnf("Online payments: connection %d, an event was %s", id, topic);
  }

  /** An event for a connection whose signing secret is lost, so that nobody can check it. */
  void connection(OnlineRecords.ConnectionState state, long id) {
    LOG.warnf("Online payments: connection %d, an event was %s", id, state);
  }
}
