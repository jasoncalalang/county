package ph.com.ridgewell.county.domain;

import java.time.Instant;
import java.util.Optional;
import ph.com.ridgewell.county.domain.SmsRules.Kind;
import ph.com.ridgewell.county.domain.SmsRules.Reason;

/**
 * A text that is due, and how things stand as it is to go (ADR 0028): it may have waited a night.
 *
 * @param at when its order was confirmed or cancelled
 * @param switchedOn whether the reseller is texted
 * @param connected whether the business has an account that texts can be sent with
 * @param order how the order stands
 * @param earlierThatDay how many texts of the same reseller came before it in its Manila day
 * @param number the reseller's, if what is stored is one
 */
public record SmsDue(
    Kind kind,
    Instant at,
    boolean switchedOn,
    boolean blocked,
    boolean connected,
    OrderRules.Status order,
    long earlierThatDay,
    Optional<String> number,
    String words) {

  /** Why it is not to go, if it is not; of several reasons the first here. */
  public Optional<Reason> whyNot(Instant now) {
    if (!SmsRules.worth(at, now)) return Optional.of(Reason.EXPIRED);
    if (!switchedOn) return Optional.of(Reason.SWITCHED_OFF);
    if (blocked) return Optional.of(Reason.BLOCKED);
    if (!connected) return Optional.of(Reason.NOT_CONNECTED);
    if (kind == Kind.CONFIRMED && order != OrderRules.Status.CONFIRMED)
      return Optional.of(Reason.OVERTAKEN);
    if (earlierThatDay >= SmsRules.A_DAY) return Optional.of(Reason.LIMIT);
    if (number.isEmpty()) return Optional.of(Reason.NO_NUMBER);
    if (!SmsText.sendable(words)) return Optional.of(Reason.REFUSED_TEXT);
    return Optional.empty();
  }
}
