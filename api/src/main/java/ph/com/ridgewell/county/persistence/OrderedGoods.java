package ph.com.ridgewell.county.persistence;

import java.util.Collection;
import java.util.List;

/**
 * A line of a purchase order with what is known of its product now: whether it is tracked, and
 * whether its own unit takes fractions. The line keeps what the product was called.
 */
record OrderedGoods(PurchaseOrderLine line, Product product, boolean fractional) {
  private static final String LINES =
      "select l, p, u.fractional from PurchaseOrderLine l"
          + " join ProductVariant v on v.tenantId = l.tenantId and v.id = l.variantId"
          + " join Product p on p.tenantId = v.tenantId and p.id = v.productId"
          + " join Unit u on u.tenantId = p.tenantId and u.id = p.unitId"
          + " where l.tenantId = :tenant and l.poId = :order order by l.id";

  private static final String PRODUCTS =
      "select v.productId from PurchaseOrderLine l"
          + " join ProductVariant v on v.tenantId = l.tenantId and v.id = l.variantId"
          + " where l.tenantId = :tenant and l.poId = :order and l.id in :lines";

  /**
   * Holds the products of these lines of a purchase order for sharing, by ascending id, so that
   * what is tracked and the unit stay as they are read. Only ids are read before the locks.
   */
  static void hold(long tenant, long order, Collection<Long> lines) {
    Product.shared(
        tenant,
        PurchaseOrderLine.getEntityManager()
            .createQuery(PRODUCTS, Long.class)
            .setParameter("tenant", tenant)
            .setParameter("order", order)
            .setParameter("lines", lines)
            .getResultList());
  }

  /** Every line of a purchase order. */
  static List<OrderedGoods> of(PurchaseOrder order) {
    return PurchaseOrderLine.getEntityManager()
        .createQuery(LINES, Object[].class)
        .setParameter("tenant", order.tenantId)
        .setParameter("order", order.id)
        .getResultStream()
        .map(row -> new OrderedGoods((PurchaseOrderLine) row[0], (Product) row[1], (Boolean) row[2]))
        .toList();
  }
}
