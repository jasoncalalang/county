package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;

/** What the sending of messages tells whoever runs the deployment (ADR 0028). */
@ApplicationScoped
public class DispatchLog {
  /** How a message goes. */
  public enum Channel {
    EMAIL
  }

  /** So many messages of a round did not go. */
  void unsent(Channel channel, int messages) {
    throw new UnsupportedOperationException();
  }

  /** A round ended before its end. */
  void broke(Channel channel) {
    throw new UnsupportedOperationException();
  }
}
