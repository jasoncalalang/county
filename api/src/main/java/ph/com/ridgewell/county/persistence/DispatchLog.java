package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import org.jboss.logging.Logger;

/**
 * What the sending of messages tells whoever runs the deployment (ADR 0028), under the rule of
 * {@link OnlineLog}: one constant line for each method, which takes only numbers and enums. Who a
 * message was for, what it said and why it did not go are in no line. NoLoggingTest holds both.
 */
@ApplicationScoped
public class DispatchLog {
  private static final Logger LOG = Logger.getLogger(DispatchLog.class);

  /** How a message goes. */
  public enum Channel {
    EMAIL,
    SMS
  }

  /** So many messages of a round did not go. */
  void unsent(Channel channel, int messages) {
    LOG.warnf("Notifications by %s: %d were not sent in this round", channel, messages);
  }

  /** A round ended before its end. */
  void broke(Channel channel) {
    LOG.errorf("Notifications by %s: a round broke off", channel);
  }
}
