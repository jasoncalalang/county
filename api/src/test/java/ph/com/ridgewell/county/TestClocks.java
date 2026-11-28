package ph.com.ridgewell.county;

import io.quarkus.arc.Unremovable;
import jakarta.annotation.Priority;
import jakarta.enterprise.inject.Alternative;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;

/** Replaces the {@link Clocks} producer in tests with a clock a test can pin. */
@Singleton
public class TestClocks {
  @Produces
  @Singleton
  @Alternative
  @Priority(1)
  @Unremovable
  TestClock clock() {
    return new TestClock();
  }
}
