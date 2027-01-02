package ph.com.ridgewell.county.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntUnaryOperator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.SmsRules;

/** When the rounds run (plan PI19, B-K1 and 3.5). The application itself is in DispatchTimerApiTest. */
class DispatchTimerTest {
  private final List<String> told = new CopyOnWriteArrayList<>();
  private final AtomicInteger rounds = new AtomicInteger();
  private final AtomicInteger roundsOfTexts = new AtomicInteger();
  private DispatchTimer timer;

  /** The same with no text ever to send. */
  private DispatchTimer timer(IntUnaryOperator email) {
    return timer(email, n -> 0);
  }

  /** A timer of a few milliseconds over rounds that end as these say of each, counted from 1. */
  private DispatchTimer timer(IntUnaryOperator email, IntUnaryOperator text) {
    timer = new DispatchTimer();
    timer.every = Optional.of(Duration.ofMillis(5));
    timer.emails =
        new EmailRound() {
          @Override
          public int run() {
            return email.applyAsInt(rounds.incrementAndGet());
          }
        };
    timer.texts =
        new SmsRound() {
          @Override
          public int run() {
            return text.applyAsInt(roundsOfTexts.incrementAndGet());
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
  void aRoundOfTextsRunsAgainAfterOneThatThrewAndIsToldOfAsOne() throws InterruptedException {
    var fourth = new CountDownLatch(1);
    timer(
            n -> 0,
            n -> {
              if (n == 1) throw new IllegalStateException("639171234567");
              if (n == 2) throw new StackOverflowError();
              if (n == 3) return 2;
              fourth.countDown();
              return 0;
            })
        .start(null);

    await(fourth);

    assertEquals(List.of("SMS broke", "SMS broke", "SMS 2"), told);
  }

  // T20: a mail server that answers nobody takes ten seconds over each email.
  @Test
  void whatTakesLongInTheOneHoldsUpNothingOfTheOther() throws InterruptedException {
    for (boolean slowEmail : new boolean[] {true, false}) {
      var release = new CountDownLatch(1);
      var third = new CountDownLatch(3);
      IntUnaryOperator slow =
          n -> {
            try {
              return release.await(10, TimeUnit.SECONDS) ? 0 : 1;
            } catch (InterruptedException e) {
              throw new IllegalStateException(e);
            }
          };
      IntUnaryOperator quick =
          n -> {
            third.countDown();
            return 0;
          };
      timer(slowEmail ? slow : quick, slowEmail ? quick : slow).start(null);
      try {
        await(third);
      } finally {
        release.countDown();
        timer.stop(null);
      }
    }
    assertEquals(List.of(), told);
  }

  @Test
  void noRoundRunsAfterShutdown() throws InterruptedException {
    var second = new CountDownLatch(4);
    IntUnaryOperator counted =
        n -> {
          if (n <= 2) second.countDown();
          return 0;
        };
    timer(counted, counted).start(null);
    await(second);

    timer.stop(null);

    int run = rounds.get() + roundsOfTexts.get();
    Thread.sleep(100);
    assertEquals(run, rounds.get() + roundsOfTexts.get());
  }

  // What is being sent is written down before the database goes: a text never could be later.
  @Test
  void shutdownWaitsForTheRoundInHandAndDoesNotInterruptIt() throws InterruptedException {
    var begun = new CountDownLatch(2);
    var ended = new AtomicInteger();
    IntUnaryOperator slow =
        n -> {
          if (n == 1) begun.countDown();
          try {
            Thread.sleep(200);
            ended.incrementAndGet();
          } catch (InterruptedException e) {
            throw new IllegalStateException(e);
          }
          return 0;
        };
    timer(slow, slow).start(null);
    await(begun);

    timer.stop(null);

    assertEquals(rounds.get() + roundsOfTexts.get(), ended.get());
    assertEquals(List.of(), told);
  }

  // C-K1: a text may take the whole deadline of its call, and is written down only after it.
  @Test
  void shutdownWaitsForATextThatTakesAsLongAsItMay() throws InterruptedException {
    var begun = new CountDownLatch(1);
    var ended = new AtomicInteger();
    timer(
            n -> 0,
            n -> {
              begun.countDown();
              try {
                Thread.sleep(SmsRules.DEADLINE.toMillis());
              } catch (InterruptedException e) {
                throw new IllegalStateException(e);
              }
              ended.incrementAndGet();
              return 0;
            })
        .start(null);
    await(begun);
    Thread.sleep(200);

    timer.stop(null);

    assertEquals(1, ended.get());
  }

  // As the tests have it, which run the rounds themselves.
  @Test
  void withoutAnIntervalNothingRuns() throws InterruptedException {
    timer(n -> 0).every = Optional.empty();

    timer.start(null);

    Thread.sleep(50);
    assertEquals(0, rounds.get() + roundsOfTexts.get());
  }
}
