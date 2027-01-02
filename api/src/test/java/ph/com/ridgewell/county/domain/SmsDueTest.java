package ph.com.ridgewell.county.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.OrderRules.Status;
import ph.com.ridgewell.county.domain.SmsRules.Kind;
import ph.com.ridgewell.county.domain.SmsRules.Reason;

/** Why a text that is due is not to go (plan PI19, C-O3). */
class SmsDueTest {
  private static final Instant NOW = Instant.parse("2026-12-31T02:00:00Z");
  private static final String WORDS = "Order 4 from Rosa was cancelled by the supplier.";

  /** A text that may go, but for what a test says of it. */
  private static final class Due {
    private Kind kind = Kind.CONFIRMED;
    private Instant at = NOW;
    private boolean switchedOn = true;
    private boolean blocked;
    private boolean connected = true;
    private Status order = Status.CONFIRMED;
    private long earlierThatDay;
    private Optional<String> number = Optional.of("639171234567");
    private String words = WORDS;

    private Optional<Reason> whyNot() {
      return new SmsDue(kind, at, switchedOn, blocked, connected, order, earlierThatDay, number, words)
          .whyNot(NOW);
    }
  }

  private static void goes(Due due) {
    assertEquals(Optional.empty(), due.whyNot());
  }

  private static void isNotSent(Reason reason, Due due) {
    assertEquals(Optional.of(reason), due.whyNot());
  }

  @Test
  void aTextGoesWhenNothingIsAgainstIt() {
    goes(new Due());
  }

  @Test
  void aTextIsWorthSendingForEighteenHours() {
    var due = new Due();
    due.at = NOW.minus(Duration.ofHours(18));
    goes(due);
    due.at = due.at.minusNanos(1000);
    isNotSent(Reason.EXPIRED, due);
  }

  @Test
  void onlyAConfirmedOrderIsSaidToBeConfirmedAndACancelledOneIsAlwaysSaidToBe() {
    for (Status status : Status.values()) {
      var due = new Due();
      due.order = status;
      if (status == Status.CONFIRMED) goes(due);
      else isNotSent(Reason.OVERTAKEN, due);
    }
    var cancelled = new Due();
    cancelled.kind = Kind.CANCELLED;
    cancelled.order = Status.CANCELLED;
    goes(cancelled);
  }

  // C-O5
  @Test
  void aResellerGetsSixTextsOfADay() {
    var due = new Due();
    due.earlierThatDay = 5;
    goes(due);
    due.earlierThatDay = 6;
    isNotSent(Reason.LIMIT, due);
  }

  // T7: no name leads to such words; whatever else did would stop here.
  @Test
  void wordsThatMayNotGoAreRefused() {
    for (String words : new String[] {WORDS + " rosa.ph", "TEST", "a".repeat(161), "\u20B1200"}) {
      var due = new Due();
      due.words = words;
      isNotSent(Reason.REFUSED_TEXT, due);
    }
  }

  /** Each thing against it taken away in turn: the one that says most of what was decided is first. */
  @Test
  void ofSeveralReasonsTheFirstIsKept() {
    var due = new Due();
    due.at = NOW.minus(Duration.ofDays(1));
    due.switchedOn = false;
    due.blocked = true;
    due.connected = false;
    due.order = Status.CANCELLED;
    due.earlierThatDay = 6;
    due.number = Optional.empty();
    due.words = "";
    isNotSent(Reason.EXPIRED, due);
    due.at = NOW;
    isNotSent(Reason.SWITCHED_OFF, due);
    due.switchedOn = true;
    isNotSent(Reason.BLOCKED, due);
    due.blocked = false;
    isNotSent(Reason.NOT_CONNECTED, due);
    due.connected = true;
    isNotSent(Reason.OVERTAKEN, due);
    due.order = Status.CONFIRMED;
    isNotSent(Reason.LIMIT, due);
    due.earlierThatDay = 0;
    isNotSent(Reason.NO_NUMBER, due);
    due.number = Optional.of("639171234567");
    isNotSent(Reason.REFUSED_TEXT, due);
    due.words = WORDS;
    goes(due);
  }
}
