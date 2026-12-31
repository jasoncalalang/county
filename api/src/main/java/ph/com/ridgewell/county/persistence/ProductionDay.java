package ph.com.ridgewell.county.persistence;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toMap;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.TypedQuery;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.RecipeRules;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;

/**
 * What the business has to make: the confirmed orders of a delivery date, added up, and what the
 * recipes of today take for them (plan PI13).
 */
@ApplicationScoped
public class ProductionDay {
  @Inject Branches branches;
  @Inject ProductionLists runs;
  @Inject Recipes recipes;
  @Inject StockNow stock;
  @Inject Tenants tenants;

  /** Whether the base unit of an order line's product took fractions when it was ordered. */
  private static final String IN_FRACTIONS =
      "case when l.contains = 1 then l.fractional else u.fractional end";

  private static final String DUE =
      " where o.tenantId = :tenant and o.deliveryDate = :date and o.status = :status";

  private static final String TO_MAKE =
      "select l.productId, p.name, v.id, v.label,"
          + " case when "
          + IN_FRACTIONS
          + " = u.fractional then u.name else max(l.baseUnitName) end,"
          + " sum(l.baseQuantity), count(distinct o.id),"
          + " case when "
          + IN_FRACTIONS
          + " = u.fractional then true else false end, o.branchId"
          + " from OrderLine l"
          + " join SalesOrder o on o.id = l.orderId and o.tenantId = l.tenantId"
          + " join Product p on p.tenantId = l.tenantId and p.id = l.productId"
          + ProductVariant.OF_ORDER_LINE
          + Unit.OF_PRODUCT
          + DUE;

  private static final String BY_VARIANT =
      " group by l.productId, p.name, v.id, v.label, u.name, u.fractional, o.branchId, "
          + IN_FRACTIONS
          + " order by l.productId, v.id, "
          + IN_FRACTIONS
          + ", o.branchId";

  /**
   * A variant to make, what was made of it for the date and what is left, both null when its
   * quantity is not in its product's unit of today: only in that do its recipe, its stock and what
   * was made count.
   */
  private record ToMake(
      long productId,
      String productName,
      long variantId,
      String variantLabel,
      String unit,
      BigDecimal quantity,
      long orders,
      BigDecimal made,
      BigDecimal left) {
    boolean inTodaysUnit() {
      return made != null;
    }

    /** With another branch's: what one makes too much of leaves the other all it has to make. */
    ToMake and(ToMake other) {
      return new ToMake(
          productId,
          productName,
          variantId,
          variantLabel,
          unit,
          quantity.add(other.quantity),
          orders + other.orders,
          made,
          inTodaysUnit() ? left.add(other.left) : null);
    }
  }

  /** What one variant to make takes of an ingredient. */
  private record Taken(Results.RecipeLine ingredient, RecipeRules.Share share) {}

  /**
   * What to make for a date: one row per variant, under its label of today and in its product's base
   * unit under that unit's name of today. Lines whose base unit took fractions where the product's
   * does not, or the other way round, are a row of their own under the name they kept, so kg is
   * never added to packs. It is the day of the branch named, with its own goods, or of every one
   * together. Below them, once each, what goes into everything that has a recipe and is
   * not made yet.
   */
  @Transactional
  public Results.ProductionRun of(String subject, Requests.NamedBranch named, String date) {
    LocalDate delivery = Orders.date(date);
    long tenant = tenants.of(subject).id;
    var at = branches.every(tenant, named);
    var toMake = toMake(tenant, at, delivery);
    var batches =
        recipes.batches(
            tenant,
            toMake.stream().filter(ToMake::inTodaysUnit).map(ToMake::variantId).toList());
    var taken = taken(toMake, batches);
    var onHand =
        stock.of(
            tenant,
            at.one(),
            Stream.concat(toMake.stream().map(ToMake::variantId), taken.keySet().stream())
                .toList());
    long unconfirmed =
        due(
                tenant,
                at,
                delivery,
                OrderRules.Status.PLACED,
                "select count(*) from SalesOrder o" + DUE,
                "",
                Long.class)
            .getSingleResult();
    return new Results.ProductionRun(
        delivery,
        toMake.stream()
            .map(row -> line(row, batches.containsKey(row.variantId()), onHand.get(row.variantId())))
            .toList(),
        taken.entrySet().stream()
            .map(each -> ingredient(each.getValue(), onHand.get(each.getKey())))
            .filter(ingredient -> ingredient.needed().signum() > 0)
            .sorted(
                Comparator.comparing(Results.ProductionIngredient::productId)
                    .thenComparing(Results.ProductionIngredient::variantId))
            .toList(),
        unconfirmed);
  }

  /** A query of the orders {@code o} of a date in this status, at these branches. */
  private static <T> TypedQuery<T> due(
      long tenant,
      OfBranch at,
      LocalDate delivery,
      OrderRules.Status status,
      String select,
      String grouped,
      Class<T> type) {
    var query =
        SalesOrder.getEntityManager()
            .createQuery(select + at.on("o.branchId") + grouped, type)
            .setParameter("tenant", tenant)
            .setParameter("date", delivery)
            .setParameter("status", status.wire());
    at.bind(query);
    return query;
  }

  /** The rows of these branches, added up by variant and by whether they are in its unit of today. */
  private List<ToMake> toMake(long tenant, OfBranch at, LocalDate delivery) {
    var atBranch = runs.madeFor(tenant, at, delivery);
    var inAll =
        atBranch.entrySet().stream()
            .collect(
                toMap(made -> made.getKey().variantId(), Map.Entry::getValue, BigDecimal::add));
    var rows =
        due(
                tenant,
                at,
                delivery,
                OrderRules.Status.CONFIRMED,
                TO_MAKE,
                BY_VARIANT,
                Object[].class)
            .getResultList();
    return List.copyOf(
        rows.stream()
            .map(row -> ofBranch(row, atBranch, inAll))
            .collect(
                toMap(
                    row -> List.of(row.variantId(), row.inTodaysUnit()),
                    row -> row,
                    ToMake::and,
                    LinkedHashMap::new))
            .values());
  }

  /** What one branch has to make: its own quantity and what is left of it, of all that was made. */
  private static ToMake ofBranch(
      Object[] row, Map<StockLevels.Place, BigDecimal> atBranch, Map<Long, BigDecimal> inAll) {
    long variant = (Long) row[2];
    var quantity = (BigDecimal) row[5];
    boolean inTodaysUnit = (Boolean) row[7];
    var here =
        atBranch.getOrDefault(
            new StockLevels.Place(variant, (Long) row[8]), BigDecimal.ZERO);
    return new ToMake(
        (Long) row[0],
        (String) row[1],
        variant,
        (String) row[3],
        (String) row[4],
        quantity,
        ((Number) row[6]).longValue(),
        inTodaysUnit ? inAll.getOrDefault(variant, BigDecimal.ZERO) : null,
        inTodaysUnit ? quantity.subtract(here).max(BigDecimal.ZERO) : null);
  }

  /** What the recipes of these variants take, by ingredient: one level, whatever is itself made. */
  private static Map<Long, List<Taken>> taken(
      List<ToMake> toMake, Map<Long, Recipes.Batch> batches) {
    return toMake.stream()
        .filter(row -> row.inTodaysUnit() && batches.containsKey(row.variantId()))
        .flatMap(
            row -> {
              var batch = batches.get(row.variantId());
              return batch.lines().stream()
                  .map(
                      line ->
                          new Taken(
                              line,
                              new RecipeRules.Share(
                                  line.quantity(), row.left(), batch.yield())));
            })
        .collect(groupingBy(taken -> taken.ingredient().ingredientVariantId()));
  }

  private static Results.ProductionLine line(ToMake row, boolean recipe, StockNow.OnHand stock) {
    boolean counted = row.inTodaysUnit() && stock != null;
    return new Results.ProductionLine(
        row.productId(),
        row.productName(),
        row.variantId(),
        row.variantLabel(),
        row.unit(),
        row.quantity(),
        row.made(),
        row.left(),
        row.orders(),
        row.inTodaysUnit() && recipe,
        counted ? stock.onHand() : null,
        counted ? stock.expired() : null);
  }

  private static Results.ProductionIngredient ingredient(List<Taken> taken, StockNow.OnHand stock) {
    var of = taken.getFirst().ingredient();
    BigDecimal needed =
        RecipeRules.needed(taken.stream().map(Taken::share).toList(), of.fractional());
    boolean counted = stock != null && stock.onHand() != null;
    return new Results.ProductionIngredient(
        of.ingredientVariantId(),
        of.productId(),
        of.productName(),
        of.variantLabel(),
        of.unitName(),
        needed,
        counted ? stock.onHand() : null,
        counted ? stock.expired() : null,
        counted
            ? RecipeRules.shortBy(needed, stock.onHand().subtract(stock.expired()))
            : null);
  }
}
