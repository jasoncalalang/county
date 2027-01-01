package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import ph.com.ridgewell.county.persistence.DispatchLog.Channel;

/** What sends the messages, on no request (ADR 0028). */
@ApplicationScoped
public class DispatchTimer {
  @Inject DispatchLog log;
  @Inject EmailRound emails;

  /** One round, and a line in the log if it left something unsent. */
  public void tick() {
    int unsent = emails.run();
    if (unsent > 0) log.unsent(Channel.EMAIL, unsent);
  }
}
