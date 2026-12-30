package ph.com.ridgewell.county.persistence;

import static ph.com.ridgewell.county.persistence.StockMoves.within;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.util.Objects;
import ph.com.ridgewell.county.domain.LotRules;
import ph.com.ridgewell.county.domain.Quantity;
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
  /** What a request to move a lot did, now or, for a replay, when its key was first used. */
  public record Outcome(boolean replay, Results.LotChange change) {}

  @Inject MovementLists movements;
  @Inject StockLevels levels;
  @Inject StockLots lots;
  @Inject StockMoves moves;
  @Inject Tenants tenants;

  /** Adds goods to the lot of a code and a date, which is made when it is new. */
  @Transactional
  public Outcome receive(String subject, long variantId, Requests.LotReceipt input) {
    var caller = tenants.caller(subject);
    var product = StockMoves.productOf(caller.tenantId(), variantId);
    var reason =
        StockRules.Reason.byHand(input.reason())
            .filter(StockRules.Reason::adds)
            .orElseThrow(() -> Refusal.field("reason", LotRules.GOODS_IN));
    boolean fractional = StockMoves.fractional(product);
    var quantity =
        within("quantity", () -> StockRules.quantity(input.quantity(), fractional));
    var typed = LotRules.Identity.typed(input.code(), input.expiresOn());
    var key = StockMoves.Key.of(input.idempotencyKey(), reason, input.note());
    return outcome(
        moves.move(
            product,
            variantId,
            key,
            m -> lots.names(typed, m) && m.change.compareTo(quantity) == 0,
            (level, at) -> {
              checkLotsTracked(product);
              var identity =
                  LotRules.identity(input.code(), input.expiresOn(), Quotes.today(at));
              within("quantity", () -> StockRules.adjusted(level.onHand, reason, quantity));
              return levels.moveLot(
                  level, lots.named(level, identity, at), key.change(quantity), caller, at);
            }));
  }

  /** Writes goods off from one lot, an expired one too, and never more than it has. */
  @Transactional
  public Outcome remove(String subject, long lotId, Requests.Adjustment input) {
    var caller = tenants.caller(subject);
    long variantId =
        StockLots.variantOf(caller.tenantId(), lotId).orElseThrow(Refusal::notFound);
    var product = StockMoves.productOf(caller.tenantId(), variantId);
    var reason =
        StockRules.Reason.byHand(input.reason())
            .filter(r -> !r.adds())
            .orElseThrow(() -> Refusal.field("reason", LotRules.WRITTEN_OFF));
    boolean fractional = StockMoves.fractional(product);
    var quantity =
        within("quantity", () -> StockRules.quantity(input.quantity(), fractional));
    var by = reason.change(quantity);
    var key = StockMoves.Key.of(input.idempotencyKey(), reason, input.note());
    return outcome(
        moves.move(
            product,
            variantId,
            key,
            m -> Objects.equals(m.lotId, lotId) && m.change.compareTo(by) == 0,
            (level, at) -> {
              checkLotsTracked(product);
              StockLot lot = StockLot.findById(lotId);
              LotRules.checkInLot(lot.onHand, quantity);
              return levels.moveLot(level, lot, key.change(by), caller, at);
            }));
  }

  /**
   * Makes one lot hold the counted total, unless it does not hold what was shown to whoever
   * counted. A lot left alone is not counted: only this one changes.
   */
  @Transactional
  public Outcome count(String subject, long lotId, Requests.StockCount input) {
    var caller = tenants.caller(subject);
    long variantId =
        StockLots.variantOf(caller.tenantId(), lotId).orElseThrow(Refusal::notFound);
    var product = StockMoves.productOf(caller.tenantId(), variantId);
    boolean fractional = StockMoves.fractional(product);
    var counted = within("counted", () -> StockRules.total(input.counted(), fractional));
    var key =
        StockMoves.Key.of(input.idempotencyKey(), StockRules.Reason.COUNT, input.note());
    return outcome(
        moves.move(
            product,
            variantId,
            key,
            m -> Objects.equals(m.lotId, lotId) && m.lotAfter().compareTo(counted) == 0,
            (level, at) -> {
              checkLotsTracked(product);
              StockLot lot = StockLot.findById(lotId);
              if (lot.onHand.compareTo(input.expectedOnHand()) != 0)
                throw Refusal.conflict(
                    "This lot now holds " + Quantity.wire(lot.onHand).toPlainString());
              return levels.moveLot(
                  level, lot, key.change(counted.subtract(lot.onHand)), caller, at);
            }));
  }

  static void checkLotsTracked(Product product) {
    if (!product.lotsTracked) throw Refusal.conflict("Lots are not tracked for this product");
  }

  /** With the lot as it is now, for a replay too. */
  private Outcome outcome(StockMoves.Moved moved) {
    var movement = moved.movement();
    var left = movements.change(movement);
    StockLot lot = StockLot.findById(movement.lotId);
    return new Outcome(
        moved.replay(),
        new Results.LotChange(
            left.level(), LotLists.row(lot, movement.variantId, Quotes.today(moved.at())), left.movement()));
  }
}
