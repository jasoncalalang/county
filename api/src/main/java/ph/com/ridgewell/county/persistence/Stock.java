package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;
import static ph.com.ridgewell.county.domain.Refusal.within;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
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

  /**
   * Starts to track a product, from a count of each of its variants at each branch, retired ones too. What open
   * orders hold is part of a count and never refuses one, unless it changed since it was shown: a
   * delivery made meanwhile, of a product not tracked yet, took goods the count still has.
   */
  @Transactional
  public Results.ProductStock start(
      String subject, long productId, List<Requests.OpeningCount> counts) {
    var caller = tenants.caller(subject);
    var product =
        Product.inTenant(caller.tenantId(), productId, PESSIMISTIC_WRITE)
            .orElseThrow(Refusal::notFound);
    var counted = counted(product, counts);
    if (product.stockTracked) throw Refusal.conflict("Stock is already tracked");
    var held = levels.heldEverywhere(product.tenantId, ProductVariant.idsOf(product));
    if (!counted.keySet().equals(held.stream().map(Place::of).collect(Collectors.toSet())))
      throw Refusal.field("counts", StockRules.EVERY_VARIANT);
    checkPromised(product.tenantId, held, counted);
    Instant at = Times.now(clock);
    product.stockTracked = true;
    for (var level : held)
      levels.move(
          level,
          StockLevels.Change.opening(counted.get(Place.of(level)).onHand().subtract(level.onHand)),
          caller,
          at);
    auditLog.record(
        caller,
        at,
        Audit.Action.STOCK_TRACKING_STARTED,
        Audit.Target.product(productId),
        List.of());
    return lists.of(product);
  }

  /**
   * Stops tracking a product: its levels and their history stay, and the next start counts again.
   * It waits for whoever holds a level: a delivery reads whether the product is tracked under those
   * alone.
   */
  @Transactional
  public Results.ProductStock stop(String subject, long productId) {
    var caller = tenants.caller(subject);
    var product =
        Product.inTenant(caller.tenantId(), productId, PESSIMISTIC_WRITE)
            .orElseThrow(Refusal::notFound);
    StockMoves.checkTracked(product);
    if (product.lotsTracked) throw Refusal.conflict("Stop lot tracking first");
    levels.heldEverywhere(product.tenantId, ProductVariant.idsOf(product));
    product.stockTracked = false;
    auditLog.record(
        caller,
        Times.now(clock),
        Audit.Action.STOCK_TRACKING_STOPPED,
        Audit.Target.product(productId),
        List.of());
    return lists.of(product);
  }

  /** Adds or removes stock by hand: which of the two, the reason says. */
  @Transactional
  public Outcome adjust(String subject, long variantId, Requests.Adjustment input) {
    var caller = tenants.caller(subject);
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
            branches.first(product.tenantId).id,
            variantId,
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
  public Outcome count(String subject, long variantId, Requests.StockCount input) {
    var caller = tenants.caller(subject);
    var product = moves.productOf(caller.tenantId(), variantId);
    boolean fractional = moves.fractional(product);
    var counted = within("counted", () -> StockRules.total(input.counted(), fractional));
    var key =
        StockMoves.Key.of(input.idempotencyKey(), StockRules.Reason.COUNT, input.note());
    return outcome(
        moves.move(
            product,
            branches.first(product.tenantId).id,
            variantId,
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
  public Results.StockRow reorderPoint(String subject, long variantId, BigDecimal point) {
    var caller = tenants.caller(subject);
    var product = moves.productOf(caller.tenantId(), variantId);
    boolean fractional = moves.fractional(product);
    var wanted =
        point == null ? null : within("reorderPoint", () -> StockRules.total(point, fractional));
    long branch = branches.first(product.tenantId).id;
    var level = levels.held(product.tenantId, branch, List.of(variantId)).getFirst();
    StockMoves.checkTracked(product);
    var changes = AuditChanges.reorderPoint(level.reorderPoint, wanted);
    level.reorderPoint = wanted;
    auditLog.recordIfChanged(
        caller,
        Times.now(clock),
        Audit.Action.REORDER_POINT_CHANGED,
        Audit.Target.variant(product.id, variantId),
        changes);
    return lists.of(level);
  }

  /** What was counted, and what the person was shown as promised of it. */
  private record Counted(BigDecimal onHand, BigDecimal expectedCommitted) {}

  /** What was counted of each variant at a branch, once, within the bounds of the product's unit. */
  private Map<Place, Counted> counted(Product product, List<Requests.OpeningCount> counts) {
    checkVariants(ProductVariant.idsOf(product), counts);
    boolean fractional = moves.fractional(product);
    Map<Place, Counted> counted = new HashMap<>();
    Map<String, String> errors = new LinkedHashMap<>();
    for (int i = 0; i < counts.size(); i++) {
      var count = counts.get(i);
      var place =
          new Place(count.variantId(), branches.at(product.tenantId, count.branch()));
      try {
        var total = StockRules.total(count.counted(), fractional);
        if (counted.put(place, new Counted(total, count.expectedCommitted())) != null)
          throw Refusal.field("counts", StockRules.EVERY_VARIANT);
      } catch (IllegalArgumentException e) {
        errors.put("counts[" + i + "].counted", e.getMessage());
      }
    }
    if (!errors.isEmpty()) throw Refusal.fields(errors);
    return counted;
  }

  /** Under the levels a delivery needs too, so what is promised cannot fall before the commit. */
  private void checkPromised(long tenantId, List<StockLevel> held, Map<Place, Counted> counted) {
    var promised = levels.committed(tenantId, held);
    for (var level : held)
      if (promised
              .getOrDefault(level.id, BigDecimal.ZERO)
              .compareTo(counted.get(Place.of(level)).expectedCommitted())
          != 0) throw Refusal.conflict("Orders changed while you were counting");
  }

  private static void checkVariants(Set<Long> variants, List<Requests.OpeningCount> counts) {
    Map<String, String> errors = new LinkedHashMap<>();
    Set<Long> named = new HashSet<>();
    for (int i = 0; i < counts.size(); i++) {
      named.add(counts.get(i).variantId());
      if (!variants.contains(counts.get(i).variantId()))
        errors.put("counts[" + i + "].variantId", "This is not a variant of this product");
    }
    if (!errors.isEmpty()) throw Refusal.fields(errors);
    if (named.size() != variants.size())
      throw Refusal.field("counts", StockRules.EVERY_VARIANT);
  }
}
