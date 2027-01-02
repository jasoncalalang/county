package ph.com.ridgewell.county.persistence;

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.IntSupplier;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import ph.com.ridgewell.county.domain.NotificationRules;
import ph.com.ridgewell.county.domain.SmsRules;
import ph.com.ridgewell.county.persistence.DispatchLog.Channel;

/**
 * What sends the messages, on no request (ADR 0028): two threads, for the emails and for the texts,
 * so that a mail server that answers nobody holds up no text. Each waits this long after a round
 * before the next. Every pod has them; the rounds see to it that none sends what another does.
 */
@ApplicationScoped
public class DispatchTimer {
  /** What a stop gives the rounds in hand: the longest that one email or one text may take. */
  private static final Duration IN_HAND =
      Collections.max(List.of(NotificationRules.MAIL_DEADLINE, SmsRules.DEADLINE));

  @Inject DispatchLog log;
  @Inject EmailRound emails;
  @Inject SmsRound texts;

  /** Nothing in the tests, which run the rounds themselves. */
  @ConfigProperty(name = "county.dispatch.every")
  Optional<Duration> every;

  private ScheduledExecutorService threads;

  void start(@Observes StartupEvent started) {
    every.ifPresent(
        pause -> {
          threads =
              Executors.newScheduledThreadPool(
                  2, Thread.ofPlatform().daemon().name("county-dispatch-", 1).factory());
          for (Runnable round : List.<Runnable>of(this::mail, this::text))
            threads.scheduleWithFixedDelay(
                round, pause.toMillis(), pause.toMillis(), TimeUnit.MILLISECONDS);
        });
  }

  /** Begins no other round, and gives those in hand time to write down what they send. */
  void stop(@Observes ShutdownEvent stopping) {
    if (threads == null) return;
    threads.shutdown();
    try {
      threads.awaitTermination(IN_HAND.toMillis(), TimeUnit.MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  /** One round of the emails. */
  public void mail() {
    round(Channel.EMAIL, emails::run);
  }

  /** One round of the texts. */
  public void text() {
    round(Channel.SMS, texts::run);
  }

  /**
   * Runs one, and writes a line to the log if it did not go well. Nothing leaves it, whatever it is:
   * one throwable would end its timer for good.
   */
  private void round(Channel channel, IntSupplier round) {
    try {
      int unsent = round.getAsInt();
      if (unsent > 0) log.unsent(channel, unsent);
    } catch (Throwable e) {
      log.broke(channel);
    }
  }
}
