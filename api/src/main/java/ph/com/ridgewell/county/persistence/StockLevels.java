package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.StockRules;

/**
 * The levels of the variants of a business (ADR 0023) and what its open orders hold of them. This
 * is the only writer of what is on hand, and each write is a movement.
 */
@ApplicationScoped
public class StockLevels {
  private static final String COMMITTED =
      "select v.id, sum(l.baseQuantity) from OrderLine l"
          + " join SalesOrder o on o.tenantId = l.tenantId and o.id = l.orderId"
          + ProductVariant.OF_ORDER_LINE
          + " where l.tenantId = :tenant and v.id in :variants and o.status in :holding"
          + " group by v.id";

  /**
   * The levels of these variants of the business, held for writing by ascending id: the last lock
   * of a transaction. What is on hand is read here as it is locked, so a level is never loaded
   * before it.
   */
  List<StockLevel> held(long tenantId, Collection<Long> variants) {
    return StockLevel.<StockLevel>find(
            "tenantId = ?1 and variantId in ?2 order by id", tenantId, variants)
        .withLock(PESSIMISTIC_WRITE)
        .list();
  }

  /** Changes what is on hand of a level this transaction holds, and writes who did it and why. */
  void move(
      StockLevel level, StockRules.Reason reason, BigDecimal onHand, Caller caller, Instant at) {
    var movement = new StockMovement();
    movement.tenantId = level.tenantId;
    movement.variantId = level.variantId;
    movement.change = onHand.subtract(level.onHand);
    movement.onHandAfter = onHand;
    movement.reason = reason.wire();
    movement.note = "";
    movement.actorUserId = caller.userId();
    movement.at = at;
    movement.persist();
    level.onHand = onHand;
  }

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
            .setParameter("holding", SalesOrder.OPEN)
            .getResultList()) committed.put((Long) row[0], (BigDecimal) row[1]);
    return committed;
  }
}
