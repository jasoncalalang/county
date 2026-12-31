package ph.com.ridgewell.county.persistence;

import static ph.com.ridgewell.county.domain.Refusal.within;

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
import java.util.TreeMap;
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

  @Inject Branches branches;
  @Inject Clock clock;
  @Inject StockLevels levels;
  @Inject ProductionLists lists;
  @Inject ProductionMoves moves;
  @Inject ProductionReplays replays;
  @Inject Recipes recipes;
  @Inject Tenants tenants;

  static final String NO_LOTS = "Lots are not tracked for this product";

  /**
   * Adds what was made to the stock of its variant and takes what went in from that of each
   * ingredient, where they are tracked, and keeps the run beside what the recipe of now asked for.
   * The key is read under the levels and before every refusal but the 404 of a variant that is not
   * there, so a replay is answered with the run it made whatever became of the stock since. A run
   * that names no branch holds the levels of the first and is then refused if there is another: an
   * add writes levels no run waits for.
   */
  @Transactional
  public Outcome record(String subject, Requests.ProductionRecord input) {
    var caller = tenants.caller(subject);
    long tenant = caller.tenantId();
    long branch = branches.at(tenant, input.branch());
    var goods = ProductionGoods.held(tenant, input);
    var tracked = ProductionGoods.tracked(levels.held(tenant, branch, goods.keySet()), goods);
    var spent = replays.of(tenant, branch, input);
    if (spent.isPresent()) return new Outcome(true, lists.of(spent.get()));
    if (input.branch().id().isEmpty()) branches.only(tenant);
    branches.checkOpen(tenant, branch);
    Instant at = Times.now(clock);
    var batch = recipes.batches(tenant, List.of(input.variantId())).get(input.variantId());
    var made = goods.get(input.variantId());
    var produced =
        within("produced", () -> StockRules.quantity(input.produced(), made.fractional()));
    var used = used(input, goods);
    var lot = lot(made.product(), input, Quotes.today(at));
    checkMost(tracked.get(input.variantId()), produced);
    var run = run(caller, branch, input, made, produced, lot, batch, at);
    var lines = lines(run, used, goods, batch);
    lines.forEach(line -> line.persist());
    moves.write(run, lot, lines, tracked, caller, at);
    return new Outcome(false, lists.of(run));
  }

  /** How much of each ingredient went in, by variant: each once, and never what was made. */
  private static Map<Long, BigDecimal> used(
      Requests.ProductionRecord input, Map<Long, ProductionGoods> goods) {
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

  private static ProductionRun run(
      Caller caller,
      long branch,
      Requests.ProductionRecord input,
      ProductionGoods goods,
      BigDecimal produced,
      Optional<LotRules.Identity> lot,
      Recipes.Batch batch,
      Instant at) {
    var run = new ProductionRun();
    run.tenantId = caller.tenantId();
    run.branchId = branch;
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
      Map<Long, ProductionGoods> goods,
      Recipes.Batch batch) {
    Map<Long, ProductionRunLine> lines = new TreeMap<>();
    if (batch != null)
      for (var of : batch.lines())
        lines.put(
            of.ingredientVariantId(),
            line(
                run,
                of.ingredientVariantId(),
                new ProductionGoods.Named(of.productName(), of.variantLabel(), of.unitName()),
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
      ProductionRun run, long ingredient, ProductionGoods.Named named, BigDecimal planned) {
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
}
