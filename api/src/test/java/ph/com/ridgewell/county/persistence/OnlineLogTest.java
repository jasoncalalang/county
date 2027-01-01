package ph.com.ridgewell.county.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.util.List;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.CapturedLog;

/** The lines of the one class that logs (plan PI17, A-L1). NoLoggingTest holds what it may take. */
@QuarkusTest
class OnlineLogTest {
  @Inject OnlineLog log;

  @Test
  void whatWasSealedAgainIsOneLineOfTwoCounts() {
    try (var captured = new CapturedLog(OnlineLog.class)) {
      log.sealedAgain(2, 1);
      assertEquals(
          List.of(
              "INFO Online payments: 2 stored secrets were sealed again under the current key, 1 did"
                  + " not open"),
          captured.lines());
    }
  }
}
