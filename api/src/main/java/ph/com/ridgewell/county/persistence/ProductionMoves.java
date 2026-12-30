package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.LotRules;

/** What a production run moves of what is tracked (plan PI13). Whoever asks holds the levels. */
@ApplicationScoped
class ProductionMoves {
  @Inject StockLevels levels;
  @Inject StockLots lots;

  /** Adds what was made, then takes each ingredient of which some went in. */
  void write(
      ProductionRun run,
      Optional<LotRules.Identity> lot,
      List<ProductionRunLine> lines,
      Map<Long, StockLevel> tracked,
      Caller caller,
      Instant at) {
    if (tracked.containsKey(run.variantId))
      add(run, lot, tracked.get(run.variantId), caller, at);
    for (var line : lines)
      if (line.used.signum() > 0 && tracked.containsKey(line.ingredientVariantId))
        levels.takeFirstExpiring(
            tracked.get(line.ingredientVariantId),
            StockLevels.Change.used(line.used, run.id),
            Quotes.today(at),
            caller,
            at);
  }

  /** Adds what was made to its lot, found or made, or to the goods in none. */
  private void add(
      ProductionRun run,
      Optional<LotRules.Identity> lot,
      StockLevel level,
      Caller caller,
      Instant at) {
    var change = StockLevels.Change.produced(run.produced, run.id);
    if (lot.isPresent())
      levels.moveLot(level, lots.named(level, lot.get(), at), change, caller, at);
    else levels.move(level, change, caller, at);
  }
}
