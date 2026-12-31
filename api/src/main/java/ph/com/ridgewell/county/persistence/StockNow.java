package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/** What there is of variants today, for a screen that says what goes in or what to make. */
@ApplicationScoped
class StockNow {
  @Inject Clock clock;
  @Inject StockLevels levels;
  @Inject StockLots lots;

  /** What is on hand of a tracked variant, and how much of that is expired. */
  record OnHand(BigDecimal onHand, BigDecimal expired) {}

  /** The stock of those of these variants that are tracked, on the day it is in Manila. */
  Map<Long, OnHand> of(long tenant, Collection<Long> variants) {
    var tracked = levels.tracked(tenant, variants);
    var held = StockLevel.<StockLevel>list("tenantId = ?1 and variantId in ?2", tenant, tracked);
    var expired = lots.expired(tenant, held, Quotes.today(Times.now(clock)));
    Map<Long, OnHand> stock = new HashMap<>();
    for (var level : held)
      stock.put(
          level.variantId,
          new OnHand(level.onHand, expired.getOrDefault(level.id, BigDecimal.ZERO)));
    return stock;
  }
}
