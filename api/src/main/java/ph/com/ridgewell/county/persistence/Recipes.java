package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.NONE;
import static jakarta.persistence.LockModeType.PESSIMISTIC_READ;
import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;
import static java.util.stream.Collectors.collectingAndThen;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toList;
import static ph.com.ridgewell.county.domain.Refusal.within;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.AuditChanges;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.StockRules;

/**
 * What the variants of the business are made of (plan PI13), one level deep. A recipe is guarded by
 * the lock of its variant's product (ADR 0013).
 */
@ApplicationScoped
public class Recipes {
  @Inject AuditLog auditLog;
  @Inject Branches branches;
  @Inject Clock clock;
  @Inject StockNow stock;
  @Inject Tenants tenants;

  /** What a batch makes, in the base unit of the made variant's product, and what goes in. */
  record Batch(BigDecimal yield, List<Results.RecipeLine> lines) {}

  private static final String LINES =
      "select r, l, v, p, u from RecipeLine l"
          + " join Recipe r on r.tenantId = l.tenantId and r.id = l.recipeId"
          + " join ProductVariant v on v.tenantId = l.tenantId and v.id = l.ingredientVariantId"
          + " join Product p on p.tenantId = v.tenantId and p.id = v.productId"
          + " join Unit u on u.tenantId = p.tenantId and u.id = p.unitId"
          + " where l.tenantId = :tenant and r.variantId in :made"
          + " order by p.id, v.id";

  private static final String IN_A_RECIPE =
      "select count(*) from ProductVariant v where v.tenantId = :tenant and v.productId = :product"
          + " and (exists (select 1 from Recipe r where r.tenantId = v.tenantId and"
          + " r.variantId = v.id) or exists (select 1 from RecipeLine l where"
          + " l.tenantId = v.tenantId and l.ingredientVariantId = v.id))";

  /**
   * The recipe of a product's variant, retired or not, with what there is at the branch named: with
   * no yield and no line for none.
   */
  @Transactional
  public Results.Recipe of(
      String subject, long productId, long variantId, Requests.NamedBranch named) {
    long tenant = tenants.caller(subject).tenantId();
    var product = Product.inTenant(tenant, productId, NONE).orElseThrow(Refusal::notFound);
    var made = ProductVariant.of(product, variantId).orElseThrow(Refusal::notFound);
    return stocked(product, view(product, made), branches.every(tenant, named).one());
  }

  /**
   * Saves the whole recipe of a product's variant in place of the one it had, under the product's
   * write lock: of two saves at once the second replaces the first.
   */
  @Transactional
  public Results.Recipe save(
      String subject, long productId, long variantId, Requests.Recipe input) {
    var caller = tenants.caller(subject);
    long tenant = caller.tenantId();
    if (productOf(tenant, variantId) != productId) throw Refusal.notFound();
    var used =
        input.lines().stream().map(line -> productOf(tenant, line.ingredientVariantId())).toList();
    var products = held(tenant, productId, used);
    var product = products.get(productId);
    var made = ProductVariant.of(product, variantId).orElseThrow(Refusal::notFound);
    BigDecimal yield =
        within("yield", () -> StockRules.quantity(input.yield(), fractional(product)));
    checkOnce(input.lines());
    for (int i = 0; i < used.size(); i++)
      check("lines[" + i + "].", input.lines().get(i), products.get(used.get(i)), variantId);
    var before = view(product, made);
    write(made, yield, input.lines());
    var saved = view(product, made);
    auditLog.recordIfChanged(
        caller,
        Times.now(clock),
        Audit.Action.RECIPE_SAVED,
        Audit.Target.variant(productId, variantId),
        AuditChanges.recipe(before, saved));
    return stocked(product, saved, Optional.empty());
  }

  /** Removes the recipe of a product's variant with its lines: nothing is done for none. */
  @Transactional
  public void remove(String subject, long productId, long variantId) {
    var caller = tenants.caller(subject);
    var product =
        Product.inTenant(caller.tenantId(), productId, PESSIMISTIC_WRITE)
            .orElseThrow(Refusal::notFound);
    var made = ProductVariant.of(product, variantId).orElseThrow(Refusal::notFound);
    var before = view(product, made);
    of(made)
        .ifPresent(
            recipe -> {
              clear(recipe);
              recipe.delete();
            });
    Recipe.flush();
    auditLog.recordIfChanged(
        caller,
        Times.now(clock),
        Audit.Action.RECIPE_REMOVED,
        Audit.Target.variant(productId, variantId),
        AuditChanges.recipe(before, view(product, made)));
  }

  /** Whether a recipe makes a variant of the product, or takes one. */
  boolean use(Product product) {
    return Recipe.getEntityManager()
            .createQuery(IN_A_RECIPE, Long.class)
            .setParameter("tenant", product.tenantId)
            .setParameter("product", product.id)
            .getSingleResult()
        > 0;
  }

  private static void clear(Recipe recipe) {
    RecipeLine.delete("tenantId = ?1 and recipeId = ?2", recipe.tenantId, recipe.id);
  }

  private static long productOf(long tenant, long variantId) {
    return ProductVariant.productOf(tenant, variantId).orElseThrow(Refusal::notFound);
  }

  /**
   * The products of a recipe, locked by ascending id: the one it makes for writing, and what goes in
   * shared, so that none changes its unit under the save.
   */
  private static Map<Long, Product> held(long tenant, long made, List<Long> used) {
    var ids = new TreeSet<>(used);
    ids.add(made);
    Map<Long, Product> products = new HashMap<>();
    for (long id : ids)
      products.put(
          id,
          Product.inTenant(tenant, id, id == made ? PESSIMISTIC_WRITE : PESSIMISTIC_READ)
              .orElseThrow(Refusal::notFound));
    return products;
  }

  private static boolean fractional(Product product) {
    return Unit.<Unit>findById(product.unitId).fractional;
  }

  private static void checkOnce(List<Requests.RecipeLine> lines) {
    if (lines.stream().map(Requests.RecipeLine::ingredientVariantId).distinct().count()
        < lines.size()) throw Refusal.field("lines", "Name each ingredient once");
  }

  /** Refuses a line of what the recipe makes, of what is no longer in use, or of no such amount. */
  private static void check(String at, Requests.RecipeLine line, Product product, long made) {
    long id = line.ingredientVariantId();
    if (id == made) throw Refusal.field(at + "ingredientVariantId", "Nothing is made of itself");
    var variant = ProductVariant.of(product, id).orElseThrow(Refusal::notFound);
    if (!product.active || !variant.active)
      throw Refusal.field(at + "ingredientVariantId", "This ingredient is no longer in use");
    within(at + "quantity", () -> StockRules.quantity(line.quantity(), fractional(product)));
  }

  private static void write(ProductVariant made, BigDecimal yield, List<Requests.RecipeLine> lines) {
    var recipe = of(made).orElseGet(Recipe::new);
    recipe.tenantId = made.tenantId;
    recipe.variantId = made.id;
    recipe.yield = yield;
    recipe.persist();
    clear(recipe);
    for (var line : lines) {
      var row = new RecipeLine();
      row.tenantId = recipe.tenantId;
      row.recipeId = recipe.id;
      row.madeVariantId = made.id;
      row.ingredientVariantId = line.ingredientVariantId();
      row.quantity = line.quantity();
      row.persist();
    }
    RecipeLine.flush();
  }

  private static Optional<Recipe> of(ProductVariant made) {
    return Recipe.find("tenantId = ?1 and variantId = ?2", made.tenantId, made.id)
        .firstResultOptional();
  }

  private Results.Recipe view(Product product, ProductVariant made) {
    var unit = Unit.<Unit>findById(product.unitId);
    var batch =
        batches(made.tenantId, List.of(made.id)).getOrDefault(made.id, new Batch(null, List.of()));
    return new Results.Recipe(
        product.id,
        made.id,
        product.name,
        made.label,
        unit.name,
        unit.fractional,
        batch.yield(),
        batch.lines());
  }

  /** The recipe of a product's variant with what there is of what goes in, at one branch. */
  private Results.Recipe stocked(Product product, Results.Recipe recipe, Optional<Long> at) {
    var stocked =
        stock.of(
            product.tenantId,
            at,
            recipe.lines().stream().map(Results.RecipeLine::ingredientVariantId).toList());
    return new Results.Recipe(
        recipe.productId(),
        recipe.variantId(),
        recipe.productName(),
        recipe.variantLabel(),
        recipe.unitName(),
        recipe.fractional(),
        product.stockTracked,
        product.lotsTracked,
        recipe.yield(),
        recipe.lines().stream()
            .map(line -> stocked(line, stocked.get(line.ingredientVariantId())))
            .toList());
  }

  /** The line with this stock of its ingredient, null for one that is not tracked. */
  private static Results.RecipeLine stocked(Results.RecipeLine line, StockNow.OnHand stock) {
    return new Results.RecipeLine(
        line.ingredientVariantId(),
        line.productId(),
        line.productName(),
        line.variantLabel(),
        line.unitName(),
        line.fractional(),
        line.quantity(),
        line.active(),
        stock != null,
        stock == null ? null : stock.onHand(),
        stock == null ? null : stock.expired());
  }

  /**
   * The recipes of those of these variants that have one, each with its lines in order. A recipe has
   * a line at least, so one query reads both as they were at one moment.
   */
  Map<Long, Batch> batches(long tenant, Collection<Long> made) {
    return RecipeLine.getEntityManager()
        .createQuery(LINES, Object[].class)
        .setParameter("tenant", tenant)
        .setParameter("made", made)
        .getResultStream()
        .collect(
            groupingBy(
                row -> ((Recipe) row[0]).variantId, collectingAndThen(toList(), Recipes::batch)));
  }

  private static Batch batch(List<Object[]> rows) {
    return new Batch(
        ((Recipe) rows.getFirst()[0]).yield, rows.stream().map(Recipes::line).toList());
  }

  private static Results.RecipeLine line(Object[] row) {
    var line = (RecipeLine) row[1];
    var variant = (ProductVariant) row[2];
    var product = (Product) row[3];
    var unit = (Unit) row[4];
    return new Results.RecipeLine(
        variant.id,
        product.id,
        product.name,
        variant.label,
        unit.name,
        unit.fractional,
        line.quantity,
        product.active && variant.active);
  }
}
