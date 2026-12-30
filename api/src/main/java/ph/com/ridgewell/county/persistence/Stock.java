package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_READ;
import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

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
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.AuditChanges;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.Quantity;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.StockRules;

/**
 * What the business does to its stock (ADR 0023), one method for each action. Lock order: the
 * product, then its levels.
 */
@ApplicationScoped
public class Stock {
  /** What a request to move stock did, now or, for a replay, when its key was first used. */
  public record Outcome(boolean replay, Results.StockChange change) {}

  @Inject AuditLog auditLog;
  @Inject Clock clock;
  @Inject MovementLists movements;
  @Inject StockLevels levels;
  @Inject StockLists lists;
  @Inject Tenants tenants;

  /**
   * Starts to track a product, from a count of each of its variants, retired ones too. What open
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
    var held = levels.held(product.tenantId, counted.keySet());
    checkPromised(product.tenantId, counts);
    Instant at = Times.now(clock);
    product.stockTracked = true;
    for (var level : held)
      levels.move(level, StockLevels.Change.opening(counted.get(level.variantId)), caller, at);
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
    checkTracked(product);
    levels.held(product.tenantId, variants(product));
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
    var product = productOf(caller.tenantId(), variantId);
    var reason =
        StockRules.Reason.byHand(input.reason())
            .orElseThrow(() -> Refusal.field("reason", StockRules.BY_HAND));
    boolean fractional = Unit.<Unit>findById(product.unitId).fractional;
    var quantity = within("quantity", () -> StockRules.quantity(input.quantity(), fractional));
    var key = new Key(input.idempotencyKey(), reason, note(input.note()));
    return move(
        caller,
        product,
        variantId,
        key,
        m -> m.change.compareTo(reason.change(quantity)) == 0,
        onHand -> within("quantity", () -> StockRules.adjusted(onHand, reason, quantity)));
  }

  /**
   * Makes what is on hand the counted total, unless it is not what was shown to whoever counted: a
   * change made meanwhile may or may not be in the count. An equal count is a movement of 0, so the
   * history says it was counted.
   */
  @Transactional
  public Outcome count(String subject, long variantId, Requests.StockCount input) {
    var caller = tenants.caller(subject);
    var product = productOf(caller.tenantId(), variantId);
    boolean fractional = Unit.<Unit>findById(product.unitId).fractional;
    var counted = within("counted", () -> StockRules.total(input.counted(), fractional));
    var key = new Key(input.idempotencyKey(), StockRules.Reason.COUNT, note(input.note()));
    return move(
        caller,
        product,
        variantId,
        key,
        m -> m.onHandAfter.compareTo(counted) == 0,
        onHand -> {
          if (onHand.compareTo(input.expectedOnHand()) != 0)
            throw Refusal.conflict(
                "Stock on hand is now " + Quantity.wire(onHand).toPlainString());
          return counted;
        });
  }

  /** Sets how little available is a reason to order a variant again, or clears it with null. */
  @Transactional
  public Results.StockRow reorderPoint(String subject, long variantId, BigDecimal point) {
    var caller = tenants.caller(subject);
    var product = productOf(caller.tenantId(), variantId);
    boolean fractional = Unit.<Unit>findById(product.unitId).fractional;
    var wanted =
        point == null ? null : within("reorderPoint", () -> StockRules.total(point, fractional));
    var level = levels.held(product.tenantId, List.of(variantId)).getFirst();
    checkTracked(product);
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

  /** The key of a request that moves stock, with what the movement says of why. */
  private record Key(UUID id, StockRules.Reason reason, String note) {
    boolean wrote(StockMovement movement) {
      return movement.reason.equals(reason.wire()) && movement.note.equals(note);
    }
  }

  /**
   * Moves a variant of a product held for sharing. The key is read under the level's lock and
   * before every other refusal, so a replay is answered whatever became of the stock since: with
   * the movement the key wrote, to the request that wrote it and to no other.
   */
  private Outcome move(
      Caller caller,
      Product product,
      long variantId,
      Key key,
      Predicate<StockMovement> sameQuantity,
      UnaryOperator<BigDecimal> after) {
    var level = levels.held(product.tenantId, List.of(variantId)).getFirst();
    var spent = levels.spent(product.tenantId, key.id()).orElse(null);
    if (spent != null) {
      if (spent.variantId != variantId || !key.wrote(spent) || !sameQuantity.test(spent))
        throw Refusal.conflict("Idempotency key already used");
      return new Outcome(true, movements.change(spent));
    }
    checkTracked(product);
    var change =
        StockLevels.Change.byHand(
            key.reason(), after.apply(level.onHand), key.note(), key.id());
    return new Outcome(false, movements.change(levels.move(level, change, caller, Times.now(clock))));
  }

  /** The product of a variant of the business, held for sharing: its tracking cannot change now. */
  private static Product productOf(long tenantId, long variantId) {
    long productId =
        ProductVariant.productOf(tenantId, variantId).orElseThrow(Refusal::notFound);
    return Product.inTenant(tenantId, productId, PESSIMISTIC_READ).orElseThrow(Refusal::notFound);
  }

  private static void checkTracked(Product product) {
    if (!product.stockTracked) throw Refusal.conflict("Stock is not tracked for this product");
  }

  /** What a rule answers, or its refusal beside the field. */
  private static BigDecimal within(String field, Supplier<BigDecimal> rule) {
    try {
      return rule.get();
    } catch (IllegalArgumentException e) {
      throw Refusal.field(field, e.getMessage());
    }
  }

  private static String note(String note) {
    return note == null ? "" : note.trim();
  }

  /** The ids of a product's variants, retired ones too. */
  private static Set<Long> variants(Product product) {
    return ProductVariant.<ProductVariant>list(
            "tenantId = ?1 and productId = ?2", product.tenantId, product.id)
        .stream()
        .map(v -> v.id)
        .collect(Collectors.toSet());
  }

  /** What was counted, by variant: each of the product's once, within the bounds of its unit. */
  private static Map<Long, BigDecimal> counted(Product product, List<Requests.OpeningCount> counts) {
    checkVariants(variants(product), counts);
    boolean fractional = Unit.<Unit>findById(product.unitId).fractional;
    Map<Long, BigDecimal> counted = new HashMap<>();
    Map<String, String> errors = new LinkedHashMap<>();
    for (int i = 0; i < counts.size(); i++)
      try {
        counted.put(counts.get(i).variantId(), StockRules.total(counts.get(i).counted(), fractional));
      } catch (IllegalArgumentException e) {
        errors.put("counts[" + i + "].counted", e.getMessage());
      }
    if (!errors.isEmpty()) throw Refusal.fields(errors);
    return counted;
  }

  /** Under the levels a delivery needs too, so what is promised cannot fall before the commit. */
  private void checkPromised(long tenantId, List<Requests.OpeningCount> counts) {
    var promised =
        levels.committed(tenantId, counts.stream().map(Requests.OpeningCount::variantId).toList());
    for (var count : counts)
      if (promised
              .getOrDefault(count.variantId(), BigDecimal.ZERO)
              .compareTo(count.expectedCommitted())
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
    if (counts.size() != variants.size() || named.size() != variants.size())
      throw Refusal.field("counts", StockRules.EVERY_VARIANT);
  }
}
