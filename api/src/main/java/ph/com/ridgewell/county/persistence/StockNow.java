package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import ph.com.ridgewell.county.domain.Results;

/** What there is of variants today, for a screen that says what goes in or what to make. */
@ApplicationScoped
class StockNow {
  @Inject Clock clock;
  @Inject StockLevels levels;
  @Inject StockLots lots;

  /** The stock of those of these variants that are tracked, on the day it is in Manila. */
  Map<Long, Results.OnHand> of(long tenant, Collection<Long> variants) {
    var tracked = levels.tracked(tenant, variants);
    var expired = lots.expired(tenant, tracked, Quotes.today(Times.now(clock)));
    Map<Long, Results.OnHand> stock = new HashMap<>();
    for (StockLevel level :
        StockLevel.<StockLevel>list("tenantId = ?1 and variantId in ?2", tenant, tracked))
      stock.put(
          level.variantId,
          new Results.OnHand(level.onHand, expired.getOrDefault(level.variantId, BigDecimal.ZERO)));
    return stock;
  }
}
