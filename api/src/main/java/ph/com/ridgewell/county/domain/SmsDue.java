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
 * @param number the reseller's, if what is stored is one
 */
public record SmsDue(
    Kind kind,
    Instant at,
    boolean switchedOn,
    boolean blocked,
    boolean connected,
    OrderRules.Status order,
    Optional<String> number,
    String words) {

  /** Why it is not to go, if it is not. */
  public Optional<Reason> whyNot(Instant now) {
    throw new UnsupportedOperationException();
  }
}
