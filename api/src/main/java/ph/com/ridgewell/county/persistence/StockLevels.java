package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.TypedQuery;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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

  private static final String OF_ORDER =
      "select v.id, sum(l.baseQuantity) from OrderLine l"
          + ProductVariant.OF_ORDER_LINE
          + " where l.tenantId = :tenant and l.orderId = :order group by v.id";

  private static final String TRACKED =
      "select v.id from ProductVariant v"
          + " join Product p on p.tenantId = v.tenantId and p.id = v.productId"
          + " where v.tenantId = :tenant and v.id in :variants and p.stockTracked = true";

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

  /**
   * Why a level becomes this much: with the note and the key of a request by hand, or the order a
   * delivery is of.
   */
  record Change(
      StockRules.Reason reason, BigDecimal onHand, String note, UUID idempotencyKey, Long orderId) {
    static Change opening(BigDecimal counted) {
      return new Change(StockRules.Reason.OPENING, counted, "", null, null);
    }

    static Change byHand(
        StockRules.Reason reason, BigDecimal onHand, String note, UUID idempotencyKey) {
      return new Change(reason, onHand, note, idempotencyKey, null);
    }

    static Change delivered(BigDecimal onHand, long orderId) {
      return new Change(StockRules.Reason.DELIVERED, onHand, "", null, orderId);
    }
  }

  /** Changes the goods of a held level that are in no lot, and writes who did it and why. */
  StockMovement move(StockLevel level, Change change, Caller caller, Instant at) {
    return write(level, null, change, caller, at);
  }

  /** Puts goods into a lot of a held level: the lot and the level gain the same. */
  StockMovement intoLot(
      StockLevel level, StockLot lot, Change change, Caller caller, Instant at) {
    lot.onHand = lot.onHand.add(change.onHand().subtract(level.onHand));
    return write(level, lot.id, change, caller, at);
  }

  private static StockMovement write(
      StockLevel level, Long lot, Change change, Caller caller, Instant at) {
    var movement = new StockMovement();
    movement.tenantId = level.tenantId;
    movement.variantId = level.variantId;
    movement.change = change.onHand().subtract(level.onHand);
    movement.onHandAfter = change.onHand();
    movement.reason = change.reason().wire();
    movement.note = change.note();
    movement.orderId = change.orderId();
    movement.lotId = lot;
    movement.actorUserId = caller.userId();
    movement.at = at;
    movement.idempotencyKey = change.idempotencyKey();
    movement.persist();
    level.onHand = change.onHand();
    return movement;
  }

  /** The levels of every variant on an order this transaction holds, tracked or not. */
  List<StockLevel> held(SalesOrder order) {
    return held(order.tenantId, quantities(order).keySet());
  }

  /**
   * Takes a delivered order off what is on hand of its tracked variants, whatever is left: the
   * goods are gone. The levels are the order's, held.
   */
  void delivered(SalesOrder order, List<StockLevel> held, Caller caller, Instant at) {
    var quantities = quantities(order);
    var tracked = tracked(order.tenantId, quantities.keySet());
    for (var level : held)
      if (tracked.contains(level.variantId)) {
        var left = StockRules.delivered(level.onHand, quantities.get(level.variantId));
        move(level, Change.delivered(left, order.id), caller, at);
      }
  }

  /**
   * Which of these variants of the business are of a tracked product. Whoever starts or stops
   * tracking holds their levels: read after those, this is final with no product locked.
   */
  Set<Long> tracked(long tenantId, Collection<Long> variants) {
    return new HashSet<>(
        ProductVariant.getEntityManager()
            .createQuery(TRACKED, Long.class)
            .setParameter("tenant", tenantId)
            .setParameter("variants", variants)
            .getResultList());
  }

  /** How much an order has of each of its variants, in the base unit. */
  private static Map<Long, BigDecimal> quantities(SalesOrder order) {
    return sums(
        OrderLine.getEntityManager()
            .createQuery(OF_ORDER, Object[].class)
            .setParameter("tenant", order.tenantId)
            .setParameter("order", order.id));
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
    return sums(
        OrderLine.getEntityManager()
            .createQuery(COMMITTED, Object[].class)
            .setParameter("tenant", tenantId)
            .setParameter("variants", variants)
            .setParameter("holding", SalesOrder.OPEN));
  }

  /** The rows of a query for a variant's id and a sum, by that id. */
  static Map<Long, BigDecimal> sums(TypedQuery<Object[]> query) {
    Map<Long, BigDecimal> sums = new HashMap<>();
    for (Object[] row : query.getResultList()) sums.put((Long) row[0], (BigDecimal) row[1]);
    return sums;
  }
}
