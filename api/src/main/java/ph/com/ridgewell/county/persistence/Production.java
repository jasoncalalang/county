package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_READ;
import static ph.com.ridgewell.county.persistence.StockMoves.within;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;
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
  /** The run of a request, made now or, for a replay, when its key was first used. */
  public record Outcome(boolean replay, Results.ProductionRecord run) {}

  @Inject Clock clock;
  @Inject StockLevels levels;
  @Inject ProductionLists lists;
  @Inject Recipes recipes;
  @Inject Tenants tenants;

  /** What a run keeps of what a variant is called. */
  private record Named(String product, String label, String unit) {}

  /** A variant of a product this transaction holds. */
  private record Goods(Product product, Named named, boolean fractional) {
    static Goods of(Product product, long variant) {
      var unit = Unit.<Unit>findById(product.unitId);
      return new Goods(
          product,
          new Named(
              product.name,
              ProductVariant.of(product, variant).orElseThrow(Refusal::notFound).label,
              unit.name),
          unit.fractional);
    }
  }

  /**
   * Adds what was made to the stock of its variant and takes what went in from that of each
   * ingredient, where they are tracked, and keeps the run beside what the recipe of now asked for.
   * The key is read under the levels and before every other refusal, so a replay is answered with
   * the run it made whatever became of the stock since.
   */
  @Transactional
  public Outcome record(String subject, Requests.ProductionRecord input) {
    var caller = tenants.caller(subject);
    long tenant = caller.tenantId();
    var goods = held(tenant, variants(input));
    var tracked = tracked(levels.held(tenant, goods.keySet()), goods);
    var spent =
        ProductionRun.<ProductionRun>find(
                "tenantId = ?1 and idempotencyKey = ?2", tenant, input.idempotencyKey())
            .firstResult();
    if (spent != null) {
      if (!made(spent, input)) throw Refusal.conflict("Idempotency key already used");
      return new Outcome(true, lists.of(spent));
    }
    Instant at = Times.now(clock);
    var batch = recipes.batches(tenant, List.of(input.variantId())).get(input.variantId());
    var made = goods.get(input.variantId());
    var produced =
        within("produced", () -> StockRules.quantity(input.produced(), made.fractional()));
    var used = used(input, goods);
    checkMost(tracked.get(input.variantId()), produced);
    var run = run(caller, input, made, produced, batch, at);
    var lines = lines(run, used, goods, batch);
    lines.forEach(line -> line.persist());
    move(run, tracked, lines, caller, at);
    return new Outcome(false, lists.of(run));
  }

  /**
   * Whether this request made the run: the same of the same, whatever was at 0, which the run also
   * has for an ingredient that was not sent.
   */
  private static boolean made(ProductionRun run, Requests.ProductionRecord input) {
    var stored =
        ProductionRunLine.<ProductionRunLine>list(
                "tenantId = ?1 and runId = ?2", run.tenantId, run.id)
            .stream()
            .map(line -> new Requests.UsedIngredient(line.ingredientVariantId, line.used));
    return run.variantId == input.variantId()
        && run.produced.compareTo(input.produced()) == 0
        && used(stored).equals(used(input.lines().stream()));
  }

  /** What went in, each as {@code variant quantity}, however the quantity was written. */
  private static List<String> used(Stream<Requests.UsedIngredient> lines) {
    return lines
        .filter(line -> line.used().signum() != 0)
        .map(line -> line.ingredientVariantId() + " " + line.used().stripTrailingZeros())
        .sorted()
        .toList();
  }

  /** How much of each ingredient went in, by variant: each once, and never what was made. */
  private static Map<Long, BigDecimal> used(
      Requests.ProductionRecord input, Map<Long, Goods> goods) {
    Map<Long, BigDecimal> used = new HashMap<>();
    for (int i = 0; i < input.lines().size(); i++) {
      var line = input.lines().get(i);
      long id = line.ingredientVariantId();
      if (id == input.variantId())
        throw Refusal.field("lines[" + i + "].ingredientVariantId", "Nothing is made of itself");
      if (used.containsKey(id)) throw Refusal.field("lines", "Name each ingredient once");
      used.put(
          id,
          within(
              "lines[" + i + "].used",
              () -> StockRules.total(line.used(), goods.get(id).fractional())));
    }
    return used;
  }

  /** Refuses to pass the most there may be on hand, as an addition by hand is; null: not tracked. */
  private static void checkMost(StockLevel level, BigDecimal produced) {
    if (level != null)
      within(
          "produced",
          () -> StockRules.adjusted(level.onHand, StockRules.Reason.PRODUCED, produced));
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

  private static ProductionRun run(
      Caller caller,
      Requests.ProductionRecord input,
      Goods goods,
      BigDecimal produced,
      Recipes.Batch batch,
      Instant at) {
    var run = new ProductionRun();
    run.tenantId = caller.tenantId();
    run.variantId = input.variantId();
    run.productName = goods.named().product();
    run.variantLabel = goods.named().label();
    run.unitName = goods.named().unit();
    run.produced = produced;
    run.yield = batch == null ? null : batch.yield();
    run.actorUserId = caller.userId();
    run.at = at;
    run.idempotencyKey = input.idempotencyKey();
    run.persist();
    return run;
  }

  /**
   * What went in, by variant: every ingredient of the recipe, at 0 when it was not sent, or the run
   * would look complete; and what was sent that the recipe lacks, which nobody planned.
   */
  private static List<ProductionRunLine> lines(
      ProductionRun run,
      Map<Long, BigDecimal> used,
      Map<Long, Goods> goods,
      Recipes.Batch batch) {
    Map<Long, ProductionRunLine> lines = new TreeMap<>();
    if (batch != null)
      for (var of : batch.lines())
        lines.put(
            of.ingredientVariantId(),
            line(
                run,
                of.ingredientVariantId(),
                new Named(of.productName(), of.variantLabel(), of.unitName()),
                RecipeRules.needed(
                    of.quantity(), run.produced, batch.yield(), of.fractional())));
    for (var each : used.entrySet())
      lines.computeIfAbsent(
              each.getKey(), id -> line(run, id, goods.get(id).named(), BigDecimal.ZERO))
          .used = each.getValue();
    return List.copyOf(lines.values());
  }

  /** An ingredient of a run of which nothing was used. */
  private static ProductionRunLine line(
      ProductionRun run, long ingredient, Named named, BigDecimal planned) {
    var line = new ProductionRunLine();
    line.tenantId = run.tenantId;
    line.runId = run.id;
    line.ingredientVariantId = ingredient;
    line.productName = named.product();
    line.variantLabel = named.label();
    line.unitName = named.unit();
    line.planned = planned;
    line.used = BigDecimal.ZERO;
    return line;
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
      List<ProductionRunLine> lines,
      Caller caller,
      Instant at) {
    if (tracked.containsKey(run.variantId))
      levels.move(
          tracked.get(run.variantId),
          StockLevels.Change.produced(run.produced, run.id),
          caller,
          at);
    for (var line : lines)
      if (line.used.signum() > 0 && tracked.containsKey(line.ingredientVariantId))
        levels.takeFirstExpiring(
            tracked.get(line.ingredientVariantId),
            StockLevels.Change.used(line.used, run.id),
            Quotes.today(at),
            caller,
            at);
  }
}
