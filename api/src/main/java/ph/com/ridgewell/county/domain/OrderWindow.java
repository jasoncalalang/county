package ph.com.ridgewell.county.domain;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Set;

/**
 * When a business takes orders: ordering hours on the days it is not closed. Pure, and
 * independent of the system timezone like {@link DeliveryDates}.
 */
public final class OrderWindow {
  private OrderWindow() {}

  /**
   * Whether ordering is open, when it next opens (null when open) and when it closes today (null
   * when closed, or when no hours are set).
   */
  public record State(boolean open, Instant opensAt, Instant closesAt) {}

  public static State state(
      Instant now,
      ZoneId zone,
      LocalTime start,
      LocalTime end,
      Set<DayOfWeek> restrictedDays) {
    throw new UnsupportedOperationException("Not built yet");
  }
}
