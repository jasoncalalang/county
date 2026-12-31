package ph.com.ridgewell.county.persistence;

import static ph.com.ridgewell.county.domain.Refusal.within;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.AuditChanges;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.LotRules;
import ph.com.ridgewell.county.domain.Quantity;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.StockRules;
import ph.com.ridgewell.county.persistence.StockLevels.Place;

/**
 * What a person does to the lots of a variant (ADR 0025), one method for each action. Lock order:
 * the product, shared, then the variant's level, under which its lots are read.
 */
@ApplicationScoped
public class Lots {
  /** What a request to move a lot did, now or, for a replay, when its key was first used. */
  public record Outcome(boolean replay, Results.LotChange change) {}

  @Inject AuditLog auditLog;
  @Inject Branches branches;
  @Inject Clock clock;
  @Inject MovementLists movements;
  @Inject StockLevels levels;
  @Inject StockLots lots;
  @Inject StockMoves moves;
  @Inject Tenants tenants;

  /** Adds goods to the lot of a code and a date, which is made when it is new. */
  @Transactional
  public Outcome receive(
      String subject, long variantId, long branchId, Requests.LotReceipt input) {
    var caller = tenants.caller(subject);
    var place = new Place(variantId, branches.inTenant(caller.tenantId(), branchId));
    var product = moves.productOf(caller.tenantId(), variantId);
    var reason =
        StockRules.Reason.byHand(input.reason())
            .filter(StockRules.Reason::adds)
            .orElseThrow(() -> Refusal.field("reason", LotRules.GOODS_IN));
    boolean fractional = moves.fractional(product);
    var quantity =
        within("quantity", () -> StockRules.quantity(input.quantity(), fractional));
    var key = StockMoves.Key.of(input.idempotencyKey(), reason, input.note());
    return into(
        product,
        place,
        LotRules.Identity.typed(input.code(), input.expiresOn()),
        key,
        quantity,
        (level, lot, at) -> {
          within("quantity", () -> StockRules.adjusted(level.onHand, reason, quantity));
          return levels.moveLot(level, lot, key.change(quantity), caller, at);
        });
  }

  /** Puts goods on hand that are in no lot into the lot of a code and a date: nothing comes in. */
  @Transactional
  public Outcome sort(
      String subject, long variantId, long branchId, Requests.LotSort input) {
    var caller = tenants.caller(subject);
    var place = new Place(variantId, branches.inTenant(caller.tenantId(), branchId));
    var product = moves.productOf(caller.tenantId(), variantId);
    boolean fractional = moves.fractional(product);
    var quantity =
        within("quantity", () -> StockRules.quantity(input.quantity(), fractional));
    var key =
        StockMoves.Key.of(input.idempotencyKey(), StockRules.Reason.LOTTED, input.note());
    return into(
        product,
        place,
        LotRules.Identity.typed(input.code(), input.expiresOn()),
        key,
        quantity,
        (level, lot, at) -> {
          LotRules.checkToSort(levels.withoutLot(level), quantity);
          return levels.sort(level, lot, key.change(quantity), caller, at);
        });
  }

  /** What puts goods into a lot of a held level, once its own rule lets them. */
  private interface Filling {
    StockMovement of(StockLevel level, StockLot lot, Instant at);
  }

  /** Fills the lot of a level that this names, which is made when it is new. */
  private Outcome into(
      Product product,
      Place place,
      LotRules.Identity typed,
      StockMoves.Key key,
      BigDecimal quantity,
      Filling filling) {
    return outcome(
        moves.move(
            product,
            place,
            key,
            m -> lots.names(typed, m) && m.change.compareTo(quantity) == 0,
            (level, at) -> {
              checkLotsTracked(product);
              var identity =
                  LotRules.identity(typed.code(), typed.expiresOn(), Quotes.today(at));
              return filling.of(level, lots.named(level, identity, at), at);
            }));
  }

  /** Writes goods off from one lot, an expired one too, and never more than it has. */
  @Transactional
  public Outcome remove(String subject, long lotId, Requests.Adjustment input) {
    var caller = tenants.caller(subject);
    var of = of(caller, lotId);
    var reason =
        StockRules.Reason.byHand(input.reason())
            .filter(r -> !r.adds())
            .orElseThrow(() -> Refusal.field("reason", LotRules.WRITTEN_OFF));
    boolean fractional = moves.fractional(of.product());
    var quantity =
        within("quantity", () -> StockRules.quantity(input.quantity(), fractional));
    var by = reason.change(quantity);
    return moveLot(
        caller,
        of,
        StockMoves.Key.of(input.idempotencyKey(), reason, input.note()),
        m -> m.change.compareTo(by) == 0,
        onHand -> {
          LotRules.checkInLot(onHand, quantity);
          return by;
        });
  }

  /**
   * Makes one lot hold the counted total, unless it does not hold what was shown to whoever
   * counted. A lot left alone is not counted: only this one changes.
   */
  @Transactional
  public Outcome count(String subject, long lotId, Requests.StockCount input) {
    var caller = tenants.caller(subject);
    var of = of(caller, lotId);
    boolean fractional = moves.fractional(of.product());
    var counted = within("counted", () -> StockRules.total(input.counted(), fractional));
    return moveLot(
        caller,
        of,
        StockMoves.Key.of(input.idempotencyKey(), StockRules.Reason.COUNT, input.note()),
        m -> m.lotAfter().compareTo(counted) == 0,
        onHand -> {
          if (onHand.compareTo(input.expectedOnHand()) != 0)
            throw Refusal.conflict(
                "This lot now holds " + Quantity.wire(onHand).toPlainString());
          return counted.subtract(onHand);
        });
  }

  /**
   * Gives a lot the code and the date it should have had, whatever it holds and whatever is still
   * tracked: the record is put right and nothing moves. Nothing merges with another lot.
   */
  @Transactional
  public Results.Lot correct(String subject, long lotId, Requests.LotCorrection input) {
    var caller = tenants.caller(subject);
    var of = of(caller, lotId);
    var level = levels.held(caller.tenantId(), of.place());
    Instant at = Times.now(clock);
    var today = Quotes.today(at);
    var identity = LotRules.identity(input.code(), input.expiresOn(), today);
    StockLot lot = StockLot.findById(lotId);
    var before = new LotRules.Identity(lot.code, lot.expiresOn);
    lots.rename(lot, identity);
    auditLog.recordAtIfChanged(
        level.branchId,
        caller,
        at,
        Audit.Action.LOT_CORRECTED,
        Audit.Target.variant(of.product().id, level.variantId),
        AuditChanges.lot(before, identity));
    return LotLists.row(lot, level.variantId, level.branchId, today);
  }

  /** A lot of the business by its id, not loaded, with where it is and the product, held. */
  private record OfLot(long lotId, Place place, Product product) {}

  private OfLot of(Caller caller, long lotId) {
    var place = lots.placeOf(caller.tenantId(), lotId).orElseThrow(Refusal::notFound);
    return new OfLot(lotId, place, moves.productOf(caller.tenantId(), place.variantId()));
  }

  /** Moves one lot, loaded once its level is held, by what the rule makes of what is in it. */
  private Outcome moveLot(
      Caller caller,
      OfLot of,
      StockMoves.Key key,
      Predicate<StockMovement> sameQuantity,
      UnaryOperator<BigDecimal> by) {
    return outcome(
        moves.move(
            of.product(),
            of.place(),
            key,
            m -> Objects.equals(m.lotId, of.lotId()) && sameQuantity.test(m),
            (level, at) -> {
              checkLotsTracked(of.product());
              StockLot lot = StockLot.findById(of.lotId());
              return levels.moveLot(level, lot, key.change(by.apply(lot.onHand)), caller, at);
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
            left.level(),
            LotLists.row(lot, movement.variantId, movement.branchId, Quotes.today(moved.at())),
            left.movement()));
  }
}
