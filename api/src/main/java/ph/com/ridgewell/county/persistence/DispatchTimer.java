package ph.com.ridgewell.county.persistence;

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import ph.com.ridgewell.county.domain.NotificationRules;
import ph.com.ridgewell.county.persistence.DispatchLog.Channel;

/**
 * What sends the messages, on no request (ADR 0028): one thread, which waits this long after each
 * round before the next. Every pod has one; the rounds see to it that none sends what another does.
 */
@ApplicationScoped
public class DispatchTimer {
  @Inject DispatchLog log;
  @Inject EmailRound emails;
  @Inject SmsRound texts;

  /** Nothing in the tests, which run the rounds themselves. */
  @ConfigProperty(name = "county.dispatch.every")
  Optional<Duration> every;

  private ScheduledExecutorService thread;

  void start(@Observes StartupEvent started) {
    every.ifPresent(
        pause -> {
          thread =
              Executors.newSingleThreadScheduledExecutor(
                  Thread.ofPlatform().daemon().name("county-dispatch").factory());
          thread.scheduleWithFixedDelay(
              this::mail, pause.toMillis(), pause.toMillis(), TimeUnit.MILLISECONDS);
        });
  }

  /** Begins no other round, and gives the one in hand time to write down what it sends. */
  void stop(@Observes ShutdownEvent stopping) {
    if (thread == null) return;
    thread.shutdown();
    try {
      thread.awaitTermination(NotificationRules.MAIL_DEADLINE.toMillis(), TimeUnit.MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  public void text() {
    throw new UnsupportedOperationException();
  }

  /**
   * One round, and a line in the log if it did not go well. Nothing leaves it, whatever it is: one
   * throwable would end the timer for good.
   */
  public void mail() {
    try {
      int unsent = emails.run();
      if (unsent > 0) log.unsent(Channel.EMAIL, unsent);
    } catch (Throwable e) {
      log.broke(Channel.EMAIL);
    }
  }
}
