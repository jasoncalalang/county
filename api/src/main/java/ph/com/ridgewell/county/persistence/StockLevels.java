package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import ph.com.ridgewell.county.domain.OrderRules;

/** The levels of the variants of a business (ADR 0023), and what its open orders hold of them. */
@ApplicationScoped
public class StockLevels {
  private static final String COMMITTED =
      "select v.id, sum(l.baseQuantity) from OrderLine l"
          + " join SalesOrder o on o.tenantId = l.tenantId and o.id = l.orderId"
          + ProductVariant.OF_ORDER_LINE
          + " where l.tenantId = :tenant and v.id in :variants and o.status in :holding"
          + " group by v.id";

  /**
   * What the placed and confirmed orders of the business hold of each of these variants, in the
   * base unit; a variant none of them holds is not in it.
   */
  Map<Long, BigDecimal> committed(long tenantId, Collection<Long> variants) {
    Map<Long, BigDecimal> committed = new HashMap<>();
    for (Object[] row :
        OrderLine.getEntityManager()
            .createQuery(COMMITTED, Object[].class)
            .setParameter("tenant", tenantId)
            .setParameter("variants", variants)
            .setParameter(
                "holding",
                List.of(OrderRules.Status.PLACED.wire(), OrderRules.Status.CONFIRMED.wire()))
            .getResultList()) committed.put((Long) row[0], (BigDecimal) row[1]);
    return committed;
  }
}
