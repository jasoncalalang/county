package ph.com.ridgewell.county;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

/**
 * The application's clock in tests: the system clock until a test pins it to an instant, and the
 * system clock again after {@link #release()}. It exists only under {@code src/test}; nothing in
 * production can move time.
 */
public final class TestClock extends Clock {
  private static final ZoneId MANILA = ZoneId.of("Asia/Manila");

  private volatile Instant pinned;

  /** The instant of a Manila local date and time such as {@code 2026-11-16T16:00:00}. */
  public static Instant manila(String local) {
    return LocalDateTime.parse(local).atZone(MANILA).toInstant();
  }

  public void pin(Instant instant) {
    pinned = instant;
  }

  public void release() {
    pinned = null;
  }

  @Override
  public Instant instant() {
    Instant at = pinned;
    return at != null ? at : Instant.now();
  }

  @Override
  public ZoneId getZone() {
    return ZoneOffset.UTC;
  }

  @Override
  public Clock withZone(ZoneId zone) {
    throw new UnsupportedOperationException("The test clock has no other zone");
  }
}
