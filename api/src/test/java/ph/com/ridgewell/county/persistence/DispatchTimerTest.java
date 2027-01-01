package ph.com.ridgewell.county.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntUnaryOperator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** When the rounds run (plan PI19, B-K1). The application itself is in DispatchTimerApiTest. */
class DispatchTimerTest {
  private final List<String> told = new CopyOnWriteArrayList<>();
  private final AtomicInteger rounds = new AtomicInteger();
  private DispatchTimer timer;

  /** A timer of a few milliseconds over rounds that end as this says of each, counted from 1. */
  private DispatchTimer timer(IntUnaryOperator round) {
    timer = new DispatchTimer();
    timer.every = Optional.of(Duration.ofMillis(5));
    timer.emails =
        new EmailRound() {
          @Override
          public int run() {
            return round.applyAsInt(rounds.incrementAndGet());
          }
        };
    timer.log =
        new DispatchLog() {
          @Override
          void unsent(Channel channel, int messages) {
            told.add(channel + " " + messages);
          }

          @Override
          void broke(Channel channel) {
            told.add(channel + " broke");
          }
        };
    return timer;
  }

  @AfterEach
  void stop() {
    timer.stop(null);
  }

  private static void await(CountDownLatch latch) throws InterruptedException {
    assertTrue(latch.await(10, TimeUnit.SECONDS), "no round in ten seconds");
  }

  @Test
  void aRoundRunsAgainAfterOneThatThrew() throws InterruptedException {
    var fourth = new CountDownLatch(1);
    timer(
            n -> {
              if (n == 1) throw new IllegalStateException("rosa@example.test");
              if (n == 2) throw new StackOverflowError();
              if (n == 3) return 2;
              fourth.countDown();
              return 0;
            })
        .start(null);

    await(fourth);

    assertEquals(List.of("EMAIL broke", "EMAIL broke", "EMAIL 2"), told);
  }

  @Test
  void noRoundRunsAfterShutdown() throws InterruptedException {
    var second = new CountDownLatch(2);
    timer(
            n -> {
              second.countDown();
              return 0;
            })
        .start(null);
    await(second);

    timer.stop(null);

    int run = rounds.get();
    Thread.sleep(100);
    assertEquals(run, rounds.get());
  }

  // An email that is being sent is written down before the database goes.
  @Test
  void shutdownWaitsForTheRoundInHandAndDoesNotInterruptIt() throws InterruptedException {
    var begun = new CountDownLatch(1);
    var ended = new AtomicBoolean();
    timer(
            n -> {
              begun.countDown();
              try {
                Thread.sleep(200);
                ended.set(true);
              } catch (InterruptedException e) {
                throw new IllegalStateException(e);
              }
              return 0;
            })
        .start(null);
    await(begun);

    timer.stop(null);

    assertTrue(ended.get());
    assertEquals(List.of(), told);
  }

  // As the tests have it, which run the rounds themselves.
  @Test
  void withoutAnIntervalNothingRuns() throws InterruptedException {
    timer(n -> 0).every = Optional.empty();

    timer.start(null);

    Thread.sleep(50);
    assertEquals(0, rounds.get());
  }
}
