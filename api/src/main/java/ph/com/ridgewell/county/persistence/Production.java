package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_READ;
import static ph.com.ridgewell.county.persistence.StockMoves.within;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.RecipeRules;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.StockRules;

/**
 * Records what was made and what went into it (plan PI13). Lock order: the products of what was
 * made and of every ingredient, shared, by ascending id, then their levels.
 */
@ApplicationScoped
public class Production {
  @Inject Clock clock;
  @Inject StockLevels levels;
  @Inject ProductionLists lists;
  @Inject Recipes recipes;
  @Inject Tenants tenants;

  /** A variant of a product this transaction holds, with what a run keeps of what it is called. */
  private record Goods(Product product, String label, String unit) {
    static Goods of(Product product, long variant) {
      return new Goods(
          product,
          ProductVariant.of(product, variant).orElseThrow(Refusal::notFound).label,
          Unit.<Unit>findById(product.unitId).name);
    }
  }

  /**
   * Adds what was made to the stock of its variant and takes what went in from that of each
   * ingredient, where they are tracked, and keeps the run beside what the recipe of now asked for.
   */
  @Transactional
  public Results.ProductionRecord record(String subject, Requests.ProductionRecord input) {
    var caller = tenants.caller(subject);
    long tenant = caller.tenantId();
    var goods = held(tenant, variants(input));
    var tracked = tracked(levels.held(tenant, goods.keySet()), goods);
    Instant at = Times.now(clock);
    var batch = recipes.batches(tenant, List.of(input.variantId())).get(input.variantId());
    if (tracked.containsKey(input.variantId()))
      within(
          "produced",
          () ->
              StockRules.adjusted(
                  tracked.get(input.variantId()).onHand,
                  StockRules.Reason.PRODUCED,
                  input.produced()));
    var run = run(caller, input, goods.get(input.variantId()), batch, at);
    for (var line : input.lines())
      write(run, line, goods.get(line.ingredientVariantId()), planned(batch, line, run.produced));
    if (batch != null)
      for (var line : batch.lines())
        if (!goods.containsKey(line.ingredientVariantId())) writeUnused(run, line, batch.yield());
    move(run, tracked, input.lines(), caller, at);
    return lists.of(run);
  }

  /** What was made and what went in. */
  private static Set<Long> variants(Requests.ProductionRecord input) {
    Set<Long> variants = new TreeSet<>();
    variants.add(input.variantId());
    for (var line : input.lines()) variants.add(line.ingredientVariantId());
    return variants;
  }

  /** These variants of the business, by id, their products locked by ascending id. */
  private static Map<Long, Goods> held(long tenant, Set<Long> variants) {
    Map<Long, Long> ids = new HashMap<>();
    for (long variant : variants)
      ids.put(variant, ProductVariant.productOf(tenant, variant).orElseThrow(Refusal::notFound));
    Map<Long, Product> products = new HashMap<>();
    for (long id : new TreeSet<>(ids.values()))
      products.put(
          id, Product.inTenant(tenant, id, PESSIMISTIC_READ).orElseThrow(Refusal::notFound));
    Map<Long, Goods> goods = new HashMap<>();
    ids.forEach((variant, product) -> goods.put(variant, Goods.of(products.get(product), variant)));
    return goods;
  }

  /** What the recipe asks for of an ingredient to make this much: nothing of one it lacks. */
  private static BigDecimal planned(
      Recipes.Batch batch, Requests.UsedIngredient line, BigDecimal produced) {
    if (batch == null) return BigDecimal.ZERO;
    return batch.lines().stream()
        .filter(of -> of.ingredientVariantId() == line.ingredientVariantId())
        .findFirst()
        .map(of -> RecipeRules.needed(of.quantity(), produced, batch.yield(), of.fractional()))
        .orElse(BigDecimal.ZERO);
  }

  private static ProductionRun run(
      Caller caller,
      Requests.ProductionRecord input,
      Goods made,
      Recipes.Batch batch,
      Instant at) {
    var run = new ProductionRun();
    run.tenantId = caller.tenantId();
    run.variantId = input.variantId();
    run.productName = made.product().name;
    run.variantLabel = made.label();
    run.unitName = made.unit();
    run.produced = input.produced();
    run.yield = batch == null ? null : batch.yield();
    run.actorUserId = caller.userId();
    run.at = at;
    run.idempotencyKey = input.idempotencyKey();
    run.persist();
    return run;
  }

  private static void write(
      ProductionRun run, Requests.UsedIngredient used, Goods ingredient, BigDecimal planned) {
    var line = new ProductionRunLine();
    line.tenantId = run.tenantId;
    line.runId = run.id;
    line.ingredientVariantId = used.ingredientVariantId();
    line.productName = ingredient.product().name;
    line.variantLabel = ingredient.label();
    line.unitName = ingredient.unit();
    line.planned = planned;
    line.used = used.used();
    line.persist();
  }

  /** An ingredient of the recipe that was not sent: the run has all of them, or it looks complete. */
  private static void writeUnused(ProductionRun run, Results.RecipeLine of, BigDecimal yield) {
    var line = new ProductionRunLine();
    line.tenantId = run.tenantId;
    line.runId = run.id;
    line.ingredientVariantId = of.ingredientVariantId();
    line.productName = of.productName();
    line.variantLabel = of.variantLabel();
    line.unitName = of.unitName();
    line.planned = RecipeRules.needed(of.quantity(), run.produced, yield, of.fractional());
    line.used = BigDecimal.ZERO;
    line.persist();
  }

  /** The held levels of what is tracked, by variant. */
  private static Map<Long, StockLevel> tracked(List<StockLevel> held, Map<Long, Goods> goods) {
    Map<Long, StockLevel> tracked = new HashMap<>();
    for (var level : held)
      if (goods.get(level.variantId).product().stockTracked) tracked.put(level.variantId, level);
    return tracked;
  }

  /** Moves what is tracked: what was made first, then each ingredient of which some went in. */
  private void move(
      ProductionRun run,
      Map<Long, StockLevel> tracked,
      List<Requests.UsedIngredient> lines,
      Caller caller,
      Instant at) {
    if (tracked.containsKey(run.variantId))
      levels.move(
          tracked.get(run.variantId),
          StockLevels.Change.produced(run.produced, run.id),
          caller,
          at);
    for (var line :
        lines.stream()
            .sorted(Comparator.comparing(Requests.UsedIngredient::ingredientVariantId))
            .toList())
      if (line.used().signum() > 0 && tracked.containsKey(line.ingredientVariantId()))
        levels.takeFirstExpiring(
            tracked.get(line.ingredientVariantId()),
            StockLevels.Change.used(line.used(), run.id),
            Quotes.today(at),
            caller,
            at);
  }
}
