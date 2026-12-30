package ph.com.ridgewell.county.persistence;

import static java.util.stream.Collectors.groupingBy;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.RecipeRules;
import ph.com.ridgewell.county.domain.Results;

/**
 * What the business has to make: the confirmed orders of a delivery date, added up, and what the
 * recipes of today take for them (plan PI13).
 */
@ApplicationScoped
public class ProductionDay {
  @Inject ProductionLists runs;
  @Inject Recipes recipes;
  @Inject StockNow stock;
  @Inject Tenants tenants;

  /** Whether the base unit of an order line's product took fractions when it was ordered. */
  private static final String IN_FRACTIONS =
      "case when l.contains = 1 then l.fractional else u.fractional end";

  private static final String TO_MAKE =
      "select l.productId, p.name, v.id, v.label,"
          + " case when "
          + IN_FRACTIONS
          + " = u.fractional then u.name else max(l.baseUnitName) end,"
          + " sum(l.baseQuantity), count(distinct o.id),"
          + " case when "
          + IN_FRACTIONS
          + " = u.fractional then true else false end"
          + " from OrderLine l"
          + " join SalesOrder o on o.id = l.orderId and o.tenantId = l.tenantId"
          + " join Product p on p.tenantId = l.tenantId and p.id = l.productId"
          + ProductVariant.OF_ORDER_LINE
          + Unit.OF_PRODUCT
          + " where o.tenantId = ?1 and o.deliveryDate = ?2 and o.status = ?3"
          + " group by l.productId, p.name, v.id, v.label, u.name, u.fractional, "
          + IN_FRACTIONS
          + " order by l.productId, v.id, "
          + IN_FRACTIONS;

  /**
   * A variant to make, and what was made of it for the date, null when its quantity is not in its
   * product's unit of today: only in that do its recipe, its stock and what was made count.
   */
  private record ToMake(
      long productId,
      String productName,
      long variantId,
      String variantLabel,
      String unit,
      BigDecimal quantity,
      long orders,
      BigDecimal made) {
    boolean inTodaysUnit() {
      return made != null;
    }

    BigDecimal left() {
      return inTodaysUnit() ? quantity.subtract(made).max(BigDecimal.ZERO) : null;
    }
  }

  /** What one variant to make takes of an ingredient. */
  private record Taken(Results.RecipeLine ingredient, RecipeRules.Share share) {}

  /**
   * What to make for a date: one row per variant, under its label of today and in its product's base
   * unit under that unit's name of today. Lines whose base unit took fractions where the product's
   * does not, or the other way round, are a row of their own under the name they kept, so kg is
   * never added to packs. Below them, once each, what goes into everything that has a recipe and is
   * not made yet.
   */
  @Transactional
  public Results.ProductionRun of(String subject, String date) {
    LocalDate delivery = Orders.date(date);
    long tenant = tenants.of(subject).id;
    var toMake = toMake(tenant, delivery);
    var batches =
        recipes.batches(
            tenant,
            toMake.stream().filter(ToMake::inTodaysUnit).map(ToMake::variantId).toList());
    var taken = taken(toMake, batches);
    var onHand =
        stock.of(
            tenant,
            Stream.concat(toMake.stream().map(ToMake::variantId), taken.keySet().stream())
                .toList());
    long unconfirmed =
        SalesOrder.count(
            "tenantId = ?1 and deliveryDate = ?2 and status = ?3",
            tenant,
            delivery,
            OrderRules.Status.PLACED.wire());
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

  private List<ToMake> toMake(long tenant, LocalDate delivery) {
    var made = runs.madeFor(tenant, delivery);
    return OrderLine.getEntityManager()
        .createQuery(TO_MAKE, Object[].class)
        .setParameter(1, tenant)
        .setParameter(2, delivery)
        .setParameter(3, OrderRules.Status.CONFIRMED.wire())
        .getResultStream()
        .map(
            r ->
                new ToMake(
                    (Long) r[0],
                    (String) r[1],
                    (Long) r[2],
                    (String) r[3],
                    (String) r[4],
                    (BigDecimal) r[5],
                    ((Number) r[6]).longValue(),
                    (Boolean) r[7] ? made.getOrDefault((Long) r[2], BigDecimal.ZERO) : null))
        .toList();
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
    return new Results.ProductionIngredient(
        of.ingredientVariantId(),
        of.productId(),
        of.productName(),
        of.variantLabel(),
        of.unitName(),
        needed,
        stock == null ? null : stock.onHand(),
        stock == null ? null : stock.expired(),
        stock == null
            ? null
            : RecipeRules.shortBy(needed, stock.onHand().subtract(stock.expired())));
  }
}
