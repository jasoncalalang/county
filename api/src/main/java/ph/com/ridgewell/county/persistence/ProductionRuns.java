package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.LocalDate;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.Results;

/** What the business has to make: the confirmed orders of a delivery date, added up. */
@ApplicationScoped
public class ProductionRuns {
  @Inject Tenants tenants;

  /** Whether the base unit of an order line's product took fractions when it was ordered. */
  private static final String IN_FRACTIONS =
      "case when l.contains = 1 then l.fractional else u.fractional end";

  private static final String TO_MAKE =
      "select l.productId, p.name, v.id, v.label,"
          + " case when "
          + IN_FRACTIONS
          + " = u.fractional then u.name else max(l.baseUnitName) end,"
          + " sum(l.baseQuantity), count(distinct o.id)"
          + " from OrderLine l"
          + " join SalesOrder o on o.id = l.orderId and o.tenantId = l.tenantId"
          + " join Product p on p.tenantId = l.tenantId and p.id = l.productId"
          + " join SellingUnit s on s.tenantId = l.tenantId and s.id = l.sellingUnitId"
          + " join ProductVariant v on v.tenantId = s.tenantId and v.id = s.variantId"
          + Unit.OF_PRODUCT
          + " where o.tenantId = ?1 and o.deliveryDate = ?2 and o.status = ?3"
          + " group by l.productId, p.name, v.id, v.label, u.name, u.fractional, "
          + IN_FRACTIONS
          + " order by l.productId, v.id, "
          + IN_FRACTIONS;

  /**
   * What to make for a date: one row per variant, under its label of today and in its product's base
   * unit under that unit's name of today. Lines whose base unit took fractions where the product's
   * does not, or the other way round, are a row of their own under the name they kept, so kg is
   * never added to packs.
   */
  @Transactional
  public Results.ProductionRun of(String subject, String date) {
    LocalDate delivery = Orders.date(date);
    long tenant = tenants.of(subject).id;
    var lines =
        OrderLine.getEntityManager()
            .createQuery(TO_MAKE, Object[].class)
            .setParameter(1, tenant)
            .setParameter(2, delivery)
            .setParameter(3, OrderRules.Status.CONFIRMED.wire())
            .getResultList()
            .stream()
            .map(
                r ->
                    new Results.ProductionLine(
                        (Long) r[0],
                        (String) r[1],
                        (Long) r[2],
                        (String) r[3],
                        (String) r[4],
                        (BigDecimal) r[5],
                        ((Number) r[6]).longValue()))
            .toList();
    long unconfirmed =
        SalesOrder.count(
            "tenantId = ?1 and deliveryDate = ?2 and status = ?3",
            tenant,
            delivery,
            OrderRules.Status.PLACED.wire());
    return new Results.ProductionRun(delivery, lines, unconfirmed);
  }
}
