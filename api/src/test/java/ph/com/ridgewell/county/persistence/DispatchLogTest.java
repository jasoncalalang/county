package ph.com.ridgewell.county.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.util.List;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.CapturedLog;
import ph.com.ridgewell.county.persistence.DispatchLog.Channel;

/** The lines of the second class that logs (plan PI19, B-G1). NoLoggingTest holds what it takes. */
@QuarkusTest
class DispatchLogTest {
  @Inject DispatchLog log;

  @Test
  void aRoundThatDidNotGoWellIsOneLineWithAKindAndACount() {
    try (var captured = new CapturedLog(DispatchLog.class)) {
      log.unsent(Channel.EMAIL, 3);
      log.broke(Channel.EMAIL);
      log.unsent(Channel.SMS, 2);
      assertEquals(
          List.of(
              "WARN Notifications by EMAIL: 3 were not sent in this round",
              "ERROR Notifications by EMAIL: a round broke off",
              "WARN Notifications by SMS: 2 were not sent in this round"),
          captured.lines());
    }
  }
}
