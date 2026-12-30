package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_READ;
import static ph.com.ridgewell.county.persistence.StockMoves.within;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.LotRules;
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
  @Inject StockLots lots;
  @Inject ProductionLists lists;
  @Inject ProductionReplays replays;
  @Inject Recipes recipes;
  @Inject Tenants tenants;

  private static final String NO_LOTS = "Lots are not tracked for this product";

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
    var spent = replays.of(tenant, input);
    if (spent.isPresent()) return new Outcome(true, lists.of(spent.get()));
    Instant at = Times.now(clock);
    var batch = recipes.batches(tenant, List.of(input.variantId())).get(input.variantId());
    var made = goods.get(input.variantId());
    var produced =
        within("produced", () -> StockRules.quantity(input.produced(), made.fractional()));
    var used = used(input, goods);
    var lot = lot(made.product(), input, Quotes.today(at));
    checkMost(tracked.get(input.variantId()), produced);
    var run = run(caller, input, made, produced, lot, batch, at);
    var lines = lines(run, used, goods, batch);
    lines.forEach(line -> line.persist());
    add(run, tracked, lot, caller, at);
    take(run, tracked, lines, caller, at);
    return new Outcome(false, lists.of(run));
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

  /**
   * What names the lot of what was made, for a product with lots; one without may be told of none.
   * {@code LotRules} calls the code of a lot {@code code}: a run has more than one thing with one.
   */
  private static Optional<LotRules.Identity> lot(
      Product made, Requests.ProductionRecord input, LocalDate today) {
    if (made.stockTracked && made.lotsTracked)
      try {
        return Optional.of(LotRules.identity(input.lotCode(), input.expiresOn(), today));
      } catch (Refusal refused) {
        String message = refused.errors().get("code");
        throw message == null ? refused : Refusal.field("lotCode", message);
      }
    var typed = LotRules.Identity.typed(input.lotCode(), input.expiresOn());
    Map<String, String> errors = new HashMap<>();
    if (!typed.code().isEmpty()) errors.put("lotCode", NO_LOTS);
    if (typed.expiresOn() != null) errors.put("expiresOn", NO_LOTS);
    if (!errors.isEmpty()) throw Refusal.fields(errors);
    return Optional.empty();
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
      Optional<LotRules.Identity> lot,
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
    run.forDate = input.forDate();
    lot.ifPresent(
        identity -> {
          run.lotCode = identity.code();
          run.expiresOn = identity.expiresOn();
        });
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

  /** Adds what was made to its lot, found or made, or to the goods in none; if it is tracked. */
  private void add(
      ProductionRun run,
      Map<Long, StockLevel> tracked,
      Optional<LotRules.Identity> lot,
      Caller caller,
      Instant at) {
    var level = tracked.get(run.variantId);
    if (level == null) return;
    var change = StockLevels.Change.produced(run.produced, run.id);
    if (lot.isPresent())
      levels.moveLot(level, lots.named(level, lot.get(), at), change, caller, at);
    else levels.move(level, change, caller, at);
  }

  /** Takes what went in of each ingredient that is tracked. */
  private void take(
      ProductionRun run,
      Map<Long, StockLevel> tracked,
      List<ProductionRunLine> lines,
      Caller caller,
      Instant at) {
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
