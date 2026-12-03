package ph.com.ridgewell.county.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/** What a staff invitation is: the form of its address, who may claim it and how long it lasts. */
public final class InvitationRules {
  public static final Duration LIFETIME = Duration.ZERO;

  private InvitationRules() {}

  /** The address as stored and matched, or nothing when it is not a plain ASCII address. */
  public static Optional<String> canonical(String text) {
    throw new UnsupportedOperationException();
  }

  /** The canonical address this token may claim an invitation for, or nothing. */
  public static Optional<String> claimable(Requests.TokenEmail token) {
    throw new UnsupportedOperationException();
  }

  /** Whether an invitation that expires at {@code expiresAt} is expired at {@code now}. */
  public static boolean expired(Instant expiresAt, Instant now) {
    throw new UnsupportedOperationException();
  }
}
