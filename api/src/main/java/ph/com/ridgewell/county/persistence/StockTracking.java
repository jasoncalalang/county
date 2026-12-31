package ph.com.ridgewell.county.persistence;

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
import java.util.stream.Collectors;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.StockRules;
import ph.com.ridgewell.county.persistence.StockLevels.Place;

/**
 * Whether the stock of a product is counted (ADR 0023), wherever its goods are. Lock order: the
 * product, then the levels of its variants in every branch.
 */
@ApplicationScoped
public class StockTracking {
  @Inject AuditLog auditLog;
  @Inject Branches branches;
  @Inject Clock clock;
  @Inject StockLevels levels;
  @Inject StockLists lists;
  @Inject StockMoves moves;
  @Inject Tenants tenants;

  /**
   * Starts to track a product, from a count of each of its variants at each open branch, retired
   * variants too; a closed branch starts from nothing. Which branches are open is read again once
   * the levels are held, which a close holds too. What open orders hold is part of a count and
   * never refuses one, unless it changed since it was shown: a delivery made meanwhile, of a
   * product not tracked yet, took goods the count still has.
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
    var variants = ProductVariant.idsOf(product);
    var open = branches.open(product.tenantId);
    if (!counted.keySet().equals(places(variants, open)))
      throw Refusal.field("counts", StockRules.EVERY_VARIANT);
    var held = levels.heldEverywhere(product.tenantId, variants);
    if (!branches.open(product.tenantId).equals(open))
      throw Refusal.conflict("Branches changed while you were counting");
    checkPromised(product.tenantId, held, counted);
    Instant at = Times.now(clock);
    product.stockTracked = true;
    for (var level : held)
      levels.move(
          level,
          StockLevels.Change.opening(
              counted.getOrDefault(Place.of(level), NOTHING).onHand().subtract(level.onHand)),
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

  /** What was counted, and what the person was shown as promised of it. */
  private record Counted(BigDecimal onHand, BigDecimal expectedCommitted) {}

  /** What a closed branch starts from: no count is taken there and no order is open. */
  private static final Counted NOTHING = new Counted(BigDecimal.ZERO, BigDecimal.ZERO);

  private static Set<Place> places(Set<Long> variants, Set<Long> branches) {
    return variants.stream()
        .flatMap(variant -> branches.stream().map(branch -> new Place(variant, branch)))
        .collect(Collectors.toSet());
  }

  /** What was counted of each variant at a branch, once, within the bounds of the product's unit. */
  private Map<Place, Counted> counted(Product product, List<Requests.OpeningCount> counts) {
    checkVariants(ProductVariant.idsOf(product), counts);
    boolean fractional = moves.fractional(product);
    Map<Place, Counted> counted = new HashMap<>();
    Map<String, String> errors = new LinkedHashMap<>();
    for (int i = 0; i < counts.size(); i++) {
      var count = counts.get(i);
      var place =
          new Place(
              count.variantId(), branches.inTenant(product.tenantId, count.branchId()));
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
              .compareTo(counted.getOrDefault(Place.of(level), NOTHING).expectedCommitted())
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
