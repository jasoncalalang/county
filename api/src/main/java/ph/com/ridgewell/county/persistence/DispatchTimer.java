package ph.com.ridgewell.county.persistence;

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Duration;
import java.util.Optional;
import ph.com.ridgewell.county.persistence.DispatchLog.Channel;

/** What sends the messages, on no request (ADR 0028). */
@ApplicationScoped
public class DispatchTimer {
  @Inject DispatchLog log;
  @Inject EmailRound emails;

  Optional<Duration> every = Optional.empty();

  void start(StartupEvent started) {
    throw new UnsupportedOperationException();
  }

  void stop(ShutdownEvent stopping) {
    throw new UnsupportedOperationException();
  }

  /** One round, and a line in the log if it left something unsent. */
  public void tick() {
    int unsent = emails.run();
    if (unsent > 0) log.unsent(Channel.EMAIL, unsent);
  }
}
