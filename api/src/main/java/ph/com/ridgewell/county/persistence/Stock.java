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
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import ph.com.ridgewell.county.domain.Audit;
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
  private static final String PRODUCT_OF =
      "select v.productId from ProductVariant v where v.tenantId = :tenant and v.id = :id";

  /** What a request to move stock did, now or, for a replay, when its key was first used. */
  public record Outcome(boolean replay, Results.StockChange change) {}

  @Inject AuditLog auditLog;
  @Inject Clock clock;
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

  /**
   * Adds or removes stock by hand: which of the two, the reason says. The key is read before every
   * other refusal under the lock, so a replay is answered whatever became of the stock since.
   */
  @Transactional
  public Outcome adjust(String subject, long variantId, Requests.Adjustment input) {
    var caller = tenants.caller(subject);
    var product = productOf(caller.tenantId(), variantId);
    var reason =
        StockRules.Reason.byHand(input.reason())
            .orElseThrow(() -> Refusal.field("reason", StockRules.BY_HAND));
    boolean fractional = Unit.<Unit>findById(product.unitId).fractional;
    var quantity = within("quantity", () -> StockRules.quantity(input.quantity(), fractional));
    var level = levels.held(product.tenantId, List.of(variantId)).getFirst();
    var note = note(input.note());
    var spent = levels.spent(product.tenantId, input.idempotencyKey());
    if (spent.isPresent())
      return replay(
          spent.get(),
          m ->
              m.variantId == variantId
                  && m.reason.equals(reason.wire())
                  && m.change.compareTo(reason.change(quantity)) == 0
                  && m.note.equals(note));
    checkTracked(product);
    var onHand = within("quantity", () -> StockRules.adjusted(level.onHand, reason, quantity));
    var change = new StockLevels.Change(reason, onHand, note, input.idempotencyKey());
    return new Outcome(
        false, lists.change(levels.move(level, change, caller, Times.now(clock))));
  }

  /** The product of a variant of the business, held for sharing: its tracking cannot change now. */
  private static Product productOf(long tenantId, long variantId) {
    long productId =
        ProductVariant.getEntityManager()
            .createQuery(PRODUCT_OF, Long.class)
            .setParameter("tenant", tenantId)
            .setParameter("id", variantId)
            .getResultStream()
            .findFirst()
            .orElseThrow(Refusal::notFound);
    return Product.inTenant(tenantId, productId, PESSIMISTIC_READ).orElseThrow(Refusal::notFound);
  }

  /** The movement a key wrote, for the request that wrote it and for no other. */
  private Outcome replay(StockMovement movement, Predicate<StockMovement> same) {
    if (!same.test(movement)) throw Refusal.conflict("Idempotency key already used");
    return new Outcome(true, lists.change(movement));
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
