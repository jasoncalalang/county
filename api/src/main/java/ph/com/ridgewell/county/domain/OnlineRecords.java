package ph.com.ridgewell.county.domain;

import java.math.BigDecimal;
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

  /**
   * What an order's link says can be paid online: the whole of what a reseller is told of payments.
   *
   * @param amount what the order owes; null when it is not offered
   * @param test whether no money would move; false when it is not offered
   * @param waiting whether a session is open, and so may be paid: also when nothing more is offered
   */
  public record Offer(boolean offered, BigDecimal amount, boolean test, boolean waiting) {}

  /** What an order's business is told of the session it has, if it is told anything. */
  public enum OrderSessionState implements Wire {
    /** It may be paid at any moment, or was and county was not told yet. */
    OPEN,
    /** It was paid with a test key: no money moved, and there is no payment. */
    TEST_PAID
  }

  public record OrderSession(OrderSessionState state, BigDecimal amount, Instant startedAt) {}

  /** Where a payer pays. Whoever has the address can, so it is never logged. */
  public record Checkout(String address) {}

  /**
   * What PayMongo says came into a session.
   *
   * @param paymentRef its id of the payment; empty when it named none county keeps
   * @param channel how it was paid, such as {@code qrph}; null when it named none county keeps
   */
  public record Arrival(String paymentRef, BigDecimal amount, String channel) {}

  /** What PayMongo says of a session. What county does not know for certain is not understood. */
  public enum Kind {
    ACTIVE,
    EXPIRED,
    PAID,
    NOT_UNDERSTOOD
  }

  /** A session as PayMongo told it, with what came when it is paid and null otherwise. */
  public record Reading(Kind kind, Arrival arrival) {}
}
