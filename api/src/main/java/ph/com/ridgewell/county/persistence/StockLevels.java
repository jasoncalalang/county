package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.StockRules;

/**
 * The levels of the variants of a business (ADR 0023) and what its open orders hold of them. This
 * is the only writer of what is on hand, and each write is a movement.
 */
@ApplicationScoped
public class StockLevels {
  /** The lines {@code l} of open orders {@code o} of the business that hold these variants. */
  static final String HOLDING =
      " from OrderLine l"
          + " join SalesOrder o on o.tenantId = l.tenantId and o.id = l.orderId"
          + ProductVariant.OF_ORDER_LINE
          + " where l.tenantId = :tenant and v.id in :variants and o.status in :holding";

  private static final String COMMITTED =
      "select v.id, sum(l.baseQuantity)" + HOLDING + " group by v.id";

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

  /** Why a level becomes this much, with the note and the key of the request that says so. */
  record Change(StockRules.Reason reason, BigDecimal onHand, String note, UUID idempotencyKey) {
    static Change opening(BigDecimal counted) {
      return new Change(StockRules.Reason.OPENING, counted, "", null);
    }
  }

  /** Changes what is on hand of a level this transaction holds, and writes who did it and why. */
  StockMovement move(StockLevel level, Change change, Caller caller, Instant at) {
    var movement = new StockMovement();
    movement.tenantId = level.tenantId;
    movement.variantId = level.variantId;
    movement.change = change.onHand().subtract(level.onHand);
    movement.onHandAfter = change.onHand();
    movement.reason = change.reason().wire();
    movement.note = change.note();
    movement.actorUserId = caller.userId();
    movement.at = at;
    movement.idempotencyKey = change.idempotencyKey();
    movement.persist();
    level.onHand = change.onHand();
    return movement;
  }

  /** The movement of the business that this key wrote, whichever variant it is of. */
  Optional<StockMovement> spent(long tenantId, UUID idempotencyKey) {
    return StockMovement.find("tenantId = ?1 and idempotencyKey = ?2", tenantId, idempotencyKey)
        .firstResultOptional();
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
