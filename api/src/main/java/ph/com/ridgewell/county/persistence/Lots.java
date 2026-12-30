package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import ph.com.ridgewell.county.domain.LotRules;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.StockRules;

/**
 * What a person does to the lots of a variant (ADR 0025), one method for each action. Lock order:
 * the product, shared, then the variant's level, under which its lots are read.
 */
@ApplicationScoped
public class Lots {
  @Inject Clock clock;
  @Inject MovementLists movements;
  @Inject StockLevels levels;
  @Inject StockLots lots;
  @Inject Tenants tenants;

  /** Adds goods to the lot of a code and a date, which is made when it is new. */
  @Transactional
  public Results.LotChange receive(String subject, long variantId, Requests.LotReceipt input) {
    var caller = tenants.caller(subject);
    var product = Stock.productOf(caller.tenantId(), variantId);
    var reason =
        StockRules.Reason.byHand(input.reason())
            .filter(StockRules.Reason::adds)
            .orElseThrow(() -> Refusal.field("reason", LotRules.GOODS_IN));
    boolean fractional = Unit.<Unit>findById(product.unitId).fractional;
    var quantity =
        Stock.within("quantity", () -> StockRules.quantity(input.quantity(), fractional));
    var level = levels.held(product.tenantId, List.of(variantId)).getFirst();
    Stock.checkTracked(product);
    if (!product.lotsTracked) throw Refusal.conflict("Lots are not tracked for this product");
    Instant at = Times.now(clock);
    var today = Quotes.today(at);
    var identity = LotRules.identity(input.code(), input.expiresOn(), today);
    var after =
        Stock.within("quantity", () -> StockRules.adjusted(level.onHand, reason, quantity));
    var lot = lots.named(level, identity, at);
    var change =
        StockLevels.Change.byHand(
            reason, after, Stock.note(input.note()), input.idempotencyKey());
    var movement = levels.intoLot(level, lot, change, caller, at);
    var left = movements.change(movement);
    return new Results.LotChange(
        left.level(), LotLists.row(lot, variantId, today), left.movement());
  }
}
