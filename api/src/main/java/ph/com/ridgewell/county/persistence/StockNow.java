package ph.com.ridgewell.county.persistence;

import static java.util.stream.Collectors.toMap;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/** What there is of variants today, for a screen that says what goes in or what to make. */
@ApplicationScoped
class StockNow {
  private static final OnHand OF_NO_BRANCH = new OnHand(null, null);

  @Inject Branches branches;
  @Inject Clock clock;
  @Inject StockLevels levels;
  @Inject StockLots lots;

  /**
   * What is on hand of a tracked variant, and how much of that is expired: both null of no branch
   * while the business has two open ones, since goods at one are not on the other's shelf.
   */
  record OnHand(BigDecimal onHand, BigDecimal expired) {}

  /**
   * The stock of those of these variants that are tracked, on the day it is in Manila, at one branch
   * of the business, or at the only open one when none is named.
   */
  Map<Long, OnHand> of(long tenant, Optional<Long> at, Collection<Long> variants) {
    var tracked = levels.tracked(tenant, variants);
    return at.or(() -> branches.onlyOpen(tenant))
        .map(branch -> at(tenant, branch, tracked))
        .orElseGet(() -> tracked.stream().collect(toMap(id -> id, id -> OF_NO_BRANCH)));
  }

  private Map<Long, OnHand> at(long tenant, long branch, Collection<Long> variants) {
    var held =
        StockLevel.<StockLevel>list(
            "tenantId = ?1 and branchId = ?2 and variantId in ?3", tenant, branch, variants);
    var expired = lots.expired(tenant, held, Quotes.today(Times.now(clock)));
    return held.stream()
        .collect(
            toMap(
                level -> level.variantId,
                level ->
                    new OnHand(level.onHand, expired.getOrDefault(level.id, BigDecimal.ZERO))));
  }
}
