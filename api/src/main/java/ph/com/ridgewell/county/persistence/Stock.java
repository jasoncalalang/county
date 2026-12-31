package ph.com.ridgewell.county.persistence;

import static ph.com.ridgewell.county.domain.Refusal.within;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.AuditChanges;
import ph.com.ridgewell.county.domain.LotRules;
import ph.com.ridgewell.county.domain.Quantity;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.StockRules;
import ph.com.ridgewell.county.persistence.StockLevels.Place;

/**
 * What the business does to its stock (ADR 0023), one method for each action. Lock order: the
 * product, then its levels.
 */
@ApplicationScoped
public class Stock {
  /** What a request to move stock did, now or, for a replay, when its key was first used. */
  public record Outcome(boolean replay, Results.StockChange change) {}

  @Inject AuditLog auditLog;
  @Inject Branches branches;
  @Inject Clock clock;
  @Inject MovementLists movements;
  @Inject StockLevels levels;
  @Inject StockLists lists;
  @Inject StockMoves moves;
  @Inject Tenants tenants;

  /** Adds or removes stock by hand: which of the two, the reason says. */
  @Transactional
  public Outcome adjust(
      String subject, long variantId, long branchId, Requests.Adjustment input) {
    var caller = tenants.caller(subject);
    var place = new Place(variantId, branches.inTenant(caller.tenantId(), branchId));
    var product = moves.productOf(caller.tenantId(), variantId);
    var reason =
        StockRules.Reason.byHand(input.reason())
            .orElseThrow(() -> Refusal.field("reason", StockRules.BY_HAND));
    boolean fractional = moves.fractional(product);
    var quantity =
        within("quantity", () -> StockRules.quantity(input.quantity(), fractional));
    var by = reason.change(quantity);
    var key = StockMoves.Key.of(input.idempotencyKey(), reason, input.note());
    return outcome(
        moves.move(
            product,
            place,
            key,
            m -> m.lotId == null && m.change.compareTo(by) == 0,
            (level, at) -> {
              if (product.lotsTracked) checkByLot(level, reason, quantity);
              else within("quantity", () -> StockRules.adjusted(level.onHand, reason, quantity));
              return levels.move(level, key.change(by), caller, at);
            }));
  }

  /** Of a product tracked by lot, only goods in no lot are adjusted, and none are added to them. */
  private void checkByLot(StockLevel level, StockRules.Reason reason, BigDecimal quantity) {
    if (reason.adds())
      throw Refusal.conflict("This product is tracked by lot: receive into a lot");
    LotRules.checkWithoutLot(levels.withoutLot(level), quantity);
  }

  /**
   * Makes what is on hand the counted total, unless it is not what was shown to whoever counted: a
   * change made meanwhile may or may not be in the count. An equal count is a movement of 0, so the
   * history says it was counted.
   */
  @Transactional
  public Outcome count(
      String subject, long variantId, long branchId, Requests.StockCount input) {
    var caller = tenants.caller(subject);
    var place = new Place(variantId, branches.inTenant(caller.tenantId(), branchId));
    var product = moves.productOf(caller.tenantId(), variantId);
    boolean fractional = moves.fractional(product);
    var counted = within("counted", () -> StockRules.total(input.counted(), fractional));
    var key =
        StockMoves.Key.of(input.idempotencyKey(), StockRules.Reason.COUNT, input.note());
    return outcome(
        moves.move(
            product,
            place,
            key,
            m -> m.lotId == null && m.onHandAfter.compareTo(counted) == 0,
            (level, at) -> {
              if (level.onHand.compareTo(input.expectedOnHand()) != 0)
                throw Refusal.conflict(
                    "Stock on hand is now " + Quantity.wire(level.onHand).toPlainString());
              return levels.move(level, key.change(counted.subtract(level.onHand)), caller, at);
            }));
  }

  private Outcome outcome(StockMoves.Moved moved) {
    return new Outcome(moved.replay(), movements.change(moved.movement()));
  }

  /** Sets how little available is a reason to order a variant again, or clears it with null. */
  @Transactional
  public Results.StockRow reorderPoint(
      String subject, long variantId, long branchId, BigDecimal point) {
    var caller = tenants.caller(subject);
    var place = new Place(variantId, branches.inTenant(caller.tenantId(), branchId));
    var product = moves.productOf(caller.tenantId(), variantId);
    boolean fractional = moves.fractional(product);
    var wanted =
        point == null ? null : within("reorderPoint", () -> StockRules.total(point, fractional));
    var level = levels.held(product.tenantId, place);
    branches.checkOpen(product.tenantId, place.branchId());
    StockMoves.checkTracked(product);
    var changes = AuditChanges.reorderPoint(level.reorderPoint, wanted);
    level.reorderPoint = wanted;
    auditLog.recordAtIfChanged(
        level.branchId,
        caller,
        Times.now(clock),
        Audit.Action.REORDER_POINT_CHANGED,
        Audit.Target.variant(product.id, variantId),
        changes);
    return lists.of(level);
  }
}
