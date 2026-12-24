package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import ph.com.ridgewell.county.domain.MinimumOrder;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.Quantity;
import ph.com.ridgewell.county.domain.Refusal;

/**
 * The minimum-order gate of a placement (PD9). A reseller meets a product's minimum with all
 * their non-cancelled orders for the delivery date. It is not a lock target: the tally is a
 * statement that starts after placement holds the reseller and business rows, and every other
 * writer of such an order holds them too, so it sees every committed order and no other.
 */
@ApplicationScoped
class OrderMinimums {
  /**
   * What the reseller has ordered of each product for the date, in its base unit, without cancelled
   * orders. A product with no order is absent.
   */
  Map<Long, BigDecimal> ordered(
      Reseller reseller, LocalDate deliveryDate, Collection<Long> productIds) {
    Map<Long, BigDecimal> totals = new HashMap<>();
    if (productIds.isEmpty()) return totals;
    List<Object[]> rows =
        OrderLine.getEntityManager()
            .createQuery(
                "select l.productId, sum(l.baseQuantity)"
                    + " from OrderLine l"
                    + " join SalesOrder o on o.id = l.orderId and o.tenantId = l.tenantId"
                    + " where o.tenantId = ?1 and o.resellerId = ?2 and o.deliveryDate = ?3"
                    + " and o.status <> ?4 and l.productId in ?5"
                    + " group by l.productId",
                Object[].class)
            .setParameter(1, reseller.tenantId)
            .setParameter(2, reseller.id)
            .setParameter(3, deliveryDate)
            .setParameter(4, OrderRules.Status.CANCELLED.wire())
            .setParameter(5, productIds)
            .getResultList();
    for (Object[] row : rows) totals.put((Long) row[0], (BigDecimal) row[1]);
    return totals;
  }

  /**
   * Refuses the order when it leaves a product under the minimum, naming every line of that product
   * as submitted so the reseller fixes them in one round trip. A product's lines count together,
   * in its base unit.
   */
  void check(Reseller reseller, LocalDate deliveryDate, Pricing.Priced priced) {
    var withMinimum =
        priced.lines().stream().filter(l -> l.product().minOrderQuantity.signum() > 0).toList();
    Map<Long, BigDecimal> submitted = new HashMap<>();
    for (var line : withMinimum)
      submitted.merge(line.product().id, line.baseQuantity(), BigDecimal::add);
    Map<Long, BigDecimal> ordered = ordered(reseller, deliveryDate, submitted.keySet());
    Map<String, String> shortLines = new LinkedHashMap<>();
    for (var line : withMinimum) {
      var product = line.product();
      BigDecimal already = ordered.getOrDefault(product.id, BigDecimal.ZERO);
      BigDecimal now = submitted.get(product.id);
      if (!MinimumOrder.met(product.minOrderQuantity, already, now))
        shortLines.put(
            "lines[" + line.index() + "].quantity",
            product.name
                + " has a minimum of "
                + Quantity.wire(product.minOrderQuantity)
                + " "
                + line.baseUnitName()
                + " per delivery date; this order brings you to "
                + Quantity.wire(already.add(now))
                + " "
                + line.baseUnitName()
                + " for "
                + deliveryDate);
    }
    if (!shortLines.isEmpty()) throw Refusal.fields(shortLines);
  }
}
