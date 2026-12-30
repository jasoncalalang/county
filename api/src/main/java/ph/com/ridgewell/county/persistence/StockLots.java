package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;

/**
 * The lots under the levels of a business's variants (ADR 0025), read. Whoever changes one holds
 * its level first; {@link StockLevels} is the only writer.
 */
@ApplicationScoped
class StockLots {
  private static final String IN_LOTS =
      "select s.variantId, sum(t.onHand) from StockLot t"
          + " join StockLevel s on s.tenantId = t.tenantId and s.id = t.levelId"
          + " where t.tenantId = :tenant and s.variantId in :variants group by s.variantId";

  /** How much of each of these variants is in lots; a variant with no lot is not in it. */
  Map<Long, BigDecimal> inLots(long tenantId, Collection<Long> variants) {
    return StockLevels.sums(
        StockLot.getEntityManager()
            .createQuery(IN_LOTS, Object[].class)
            .setParameter("tenant", tenantId)
            .setParameter("variants", variants));
  }
}
