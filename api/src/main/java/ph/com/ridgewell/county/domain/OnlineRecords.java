package ph.com.ridgewell.county.domain;

import java.time.Instant;

/** What the services of online payments answer (ADR 0027). No record here holds a secret. */
public final class OnlineRecords {
  private OnlineRecords() {}

  /** A business's PayMongo account: none, one by the mode of its key, or one whose key is lost. */
  public enum ConnectionState implements Wire {
    NONE,
    TEST,
    LIVE,
    UNREADABLE;

    public static ConnectionState of(OnlineRules.Mode mode) {
      return switch (mode) {
        case TEST -> TEST;
        case LIVE -> LIVE;
      };
    }
  }

  /**
   * @param available whether this deployment can keep a key at all
   * @param connectedAt null when there is none
   */
  public record Connection(boolean available, ConnectionState state, Instant connectedAt) {}
}
