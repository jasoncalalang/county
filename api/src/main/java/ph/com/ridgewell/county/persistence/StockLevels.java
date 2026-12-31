package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.TypedQuery;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.LotRules;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.StockRules;

/**
 * The levels of the variants of a business (ADR 0023) and what its open orders hold of them. This
 * is the only writer of what is on hand, and each write is a movement.
 */
@ApplicationScoped
public class StockLevels {
  private static final String ORDERED =
      " from OrderLine l"
          + " join SalesOrder o on o.tenantId = l.tenantId and o.id = l.orderId"
          + ProductVariant.OF_ORDER_LINE;

  /** The lines {@code l} of open orders {@code o} of the business that hold these variants. */
  static final String HOLDING =
      ORDERED + " where l.tenantId = :tenant and v.id in :variants and o.status in :holding";

  /** An order holds the goods of the branch it is at. */
  private static final String COMMITTED =
      "select h.id, sum(l.baseQuantity)"
          + ORDERED
          + " join StockLevel h on h.tenantId = v.tenantId and h.variantId = v.id"
          + " and h.branchId = o.branchId"
          + " where l.tenantId = :tenant and h.id in :levels and o.status in :holding"
          + " group by h.id";

  private static final String OF_ORDER =
      "select v.id, sum(l.baseQuantity) from OrderLine l"
          + ProductVariant.OF_ORDER_LINE
          + " where l.tenantId = :tenant and l.orderId = :order group by v.id";

  private static final String TRACKED =
      "select v.id from ProductVariant v"
          + " join Product p on p.tenantId = v.tenantId and p.id = v.productId"
          + " where v.tenantId = :tenant and v.id in :variants and p.stockTracked = true";

  private static final String WITH_STOCK =
      "select count(s) from StockLevel s"
          + " join ProductVariant v on v.tenantId = s.tenantId and v.id = s.variantId"
          + " join Product p on p.tenantId = v.tenantId and p.id = v.productId"
          + " where s.tenantId = :tenant and s.branchId = :branch and p.stockTracked = true"
          + " and (s.onHand <> 0 or exists"
          + " (select 1 from StockLot t where t.levelId = s.id and t.onHand <> 0))";

  @Inject StockLots lots;

  /** What names a level: a variant at a branch. */
  record Place(long variantId, long branchId) {
    static Place of(StockLevel level) {
      return new Place(level.variantId, level.branchId);
    }
  }

  /**
   * The levels of these variants at a branch of the business, held for writing by ascending id: the
   * last lock of a transaction. What is on hand is read here as it is locked, so a level is never
   * loaded before it.
   */
  List<StockLevel> held(long tenantId, long branchId, Collection<Long> variants) {
    return StockLevel.<StockLevel>find(
            "tenantId = ?1 and branchId = ?2 and variantId in ?3 order by id",
            tenantId,
            branchId,
            variants)
        .withLock(PESSIMISTIC_WRITE)
        .list();
  }

  /** The levels of these variants at these branches, held alike. */
  List<StockLevel> held(long tenantId, List<Long> branches, Collection<Long> variants) {
    return StockLevel.<StockLevel>find(
            "tenantId = ?1 and branchId in ?2 and variantId in ?3 order by id",
            tenantId,
            branches,
            variants)
        .withLock(PESSIMISTIC_WRITE)
        .list();
  }

  /** Every level of a branch of the business, held alike, tracked or not. */
  List<StockLevel> heldAt(long tenantId, long branchId) {
    return StockLevel.<StockLevel>find(
            "tenantId = ?1 and branchId = ?2 order by id", tenantId, branchId)
        .withLock(PESSIMISTIC_WRITE)
        .list();
  }

  /** How many tracked levels of the branch have goods, or fewer than none, in a lot or in none. */
  long withStock(long tenant, long branch) {
    return StockLevel.getEntityManager()
        .createQuery(WITH_STOCK, Long.class)
        .setParameter("tenant", tenant)
        .setParameter("branch", branch)
        .getSingleResult();
  }

  /** One level of the business, held for writing. */
  StockLevel held(long tenantId, Place place) {
    return held(tenantId, place.branchId(), List.of(place.variantId())).getFirst();
  }

  /**
   * The levels of these variants in every branch, held alike, for what turns the tracking of a
   * product or of its lots on or off: that is the product's, wherever its goods are.
   */
  List<StockLevel> heldEverywhere(long tenantId, Collection<Long> variants) {
    return StockLevel.<StockLevel>find(
            "tenantId = ?1 and variantId in ?2 order by id", tenantId, variants)
        .withLock(PESSIMISTIC_WRITE)
        .list();
  }

  /**
   * How much more there is, below 0 for less, and why: with the note and the key of a request by
   * hand, or the order a delivery is of, the run that made it or used it, the receipt it came with,
   * or the transfer it went or came by.
   */
  record Change(
      StockRules.Reason reason,
      BigDecimal by,
      String note,
      UUID idempotencyKey,
      Long orderId,
      Long productionRunId,
      Long purchaseReceiptId,
      Long transferId) {
    static Change opening(BigDecimal by) {
      return new Change(StockRules.Reason.OPENING, by, "", null, null, null, null, null);
    }

    static Change byHand(
        StockRules.Reason reason, BigDecimal by, String note, UUID idempotencyKey) {
      return new Change(reason, by, note, idempotencyKey, null, null, null, null);
    }

    static Change delivered(BigDecimal quantity, long orderId) {
      return new Change(
          StockRules.Reason.DELIVERED, quantity.negate(), "", null, orderId, null, null, null);
    }

    static Change lotted(BigDecimal by) {
      return new Change(StockRules.Reason.LOTTED, by, "", null, null, null, null, null);
    }

    /** What a run made; the key is the run's. */
    static Change produced(BigDecimal quantity, long runId) {
      return ofRun(StockRules.Reason.PRODUCED, quantity, runId);
    }

    /** What went into what a run made. */
    static Change used(BigDecimal quantity, long runId) {
      return ofRun(StockRules.Reason.USED, quantity, runId);
    }

    private static Change ofRun(StockRules.Reason reason, BigDecimal quantity, long runId) {
      return new Change(reason, reason.change(quantity), "", null, null, runId, null, null);
    }

    /** What came for a purchase order; the key is the receipt's. */
    static Change received(BigDecimal quantity, long receiptId) {
      return new Change(
          StockRules.Reason.RECEIVED, quantity, "", null, null, null, receiptId, null);
    }

    /** What went to another branch; the key is the transfer's, and so is the note. */
    static Change sent(BigDecimal quantity, long transferId) {
      return ofTransfer(StockRules.Reason.TRANSFER_OUT, quantity, transferId);
    }

    /** What came from another branch. */
    static Change arrived(BigDecimal quantity, long transferId) {
      return ofTransfer(StockRules.Reason.TRANSFER_IN, quantity, transferId);
    }

    private static Change ofTransfer(
        StockRules.Reason reason, BigDecimal quantity, long transferId) {
      return new Change(
          reason, reason.change(quantity), "", null, null, null, null, transferId);
    }

    /** Less of this much, for the same reason. */
    private Change part(BigDecimal quantity) {
      return new Change(
          reason,
          quantity.negate(),
          note,
          idempotencyKey,
          orderId,
          productionRunId,
          purchaseReceiptId,
          transferId);
    }
  }

  /** Changes the goods of a held level that are in no lot, and writes who did it and why. */
  StockMovement move(StockLevel level, Change change, Caller caller, Instant at) {
    return write(level, null, change, caller, at);
  }

  /**
   * Changes the goods of a lot of a held level: the lot and the level change by the same. A lot
   * with nothing in it is not filled while as many as may be hold stock.
   */
  StockMovement moveLot(
      StockLevel level, StockLot lot, Change change, Caller caller, Instant at) {
    boolean fills = lot.onHand.signum() == 0 && change.by().signum() > 0;
    if (fills && lots.withStock(level) >= LotRules.MAX_WITH_STOCK)
      throw Refusal.conflict(
          "This variant already has " + LotRules.MAX_WITH_STOCK + " lots with stock");
    lot.onHand = lot.onHand.add(change.by());
    return write(level, lot.id, change, caller, at);
  }

  /**
   * Puts goods of a held level that are in no lot into one, in two movements: what is on hand
   * stays. The one that names the lot has the note and the key.
   */
  StockMovement sort(StockLevel level, StockLot lot, Change change, Caller caller, Instant at) {
    move(level, Change.lotted(change.by().negate()), caller, at);
    return moveLot(level, lot, change, caller, at);
  }

  /** Puts what every lot of a held level holds with the goods in no lot: what is on hand stays. */
  void emptyLots(StockLevel level, Caller caller, Instant at) {
    for (var lot : lots.open(level)) {
      BigDecimal held = lot.onHand;
      moveLot(level, lot, Change.lotted(held.negate()), caller, at);
      move(level, Change.lotted(held), caller, at);
    }
  }

  /**
   * Takes what a change takes from a held level, out of the lots that expire first on this day, and what
   * they do not hold out of the goods in no lot: one movement for each. It is never refused.
   */
  void takeFirstExpiring(
      StockLevel level, Change change, LocalDate today, Caller caller, Instant at) {
    var open = lots.open(level);
    var picked =
        LotRules.pick(
            open.stream().map(l -> new LotRules.Lot(l.id, l.expiresOn, l.onHand)).toList(),
            change.by().negate(),
            today);
    for (var taken : picked.lots()) {
      var lot = open.stream().filter(l -> l.id == taken.lotId()).findFirst().orElseThrow();
      moveLot(level, lot, change.part(taken.quantity()), caller, at);
    }
    if (picked.withoutLot().signum() > 0)
      move(level, change.part(picked.withoutLot()), caller, at);
  }

  private static StockMovement write(
      StockLevel level, Long lot, Change change, Caller caller, Instant at) {
    level.onHand = level.onHand.add(change.by());
    var movement = new StockMovement();
    movement.tenantId = level.tenantId;
    movement.variantId = level.variantId;
    movement.branchId = level.branchId;
    movement.change = change.by();
    movement.onHandAfter = level.onHand;
    movement.reason = change.reason().wire();
    movement.note = change.note();
    movement.orderId = change.orderId();
    movement.lotId = lot;
    movement.productionRunId = change.productionRunId();
    movement.purchaseReceiptId = change.purchaseReceiptId();
    movement.transferId = change.transferId();
    movement.actorUserId = caller.userId();
    movement.at = at;
    movement.idempotencyKey = change.idempotencyKey();
    movement.persist();
    return movement;
  }

  /** How much of a held level is in no lot: below 0 when more left than the lots held. */
  BigDecimal withoutLot(StockLevel level) {
    var inLots = lots.inLots(level.tenantId, List.of(level));
    return level.onHand.subtract(inLots.getOrDefault(level.id, BigDecimal.ZERO));
  }

  /**
   * The levels of every variant on an order this transaction holds, tracked or not, at the branch
   * it was placed at.
   */
  List<StockLevel> held(SalesOrder order) {
    return held(order.tenantId, order.branchId, quantities(order).keySet());
  }

  /**
   * Takes a delivered order off what is on hand of its tracked variants, whatever is left: the
   * goods are gone. The levels are the order's, held.
   */
  void delivered(SalesOrder order, List<StockLevel> held, Caller caller, Instant at) {
    var quantities = quantities(order);
    var tracked = tracked(order.tenantId, quantities.keySet());
    for (var level : held)
      if (tracked.contains(level.variantId))
        takeFirstExpiring(
            level,
            Change.delivered(quantities.get(level.variantId), order.id),
            Quotes.today(at),
            caller,
            at);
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
   * What the placed and confirmed orders of the business hold of each of these levels, by its id
   * and in the base unit; a level none of them holds is not in it.
   */
  Map<Long, BigDecimal> committed(long tenantId, Collection<StockLevel> levels) {
    return sums(
        OrderLine.getEntityManager()
            .createQuery(COMMITTED, Object[].class)
            .setParameter("tenant", tenantId)
            .setParameter("levels", ids(levels))
            .setParameter("holding", SalesOrder.OPEN));
  }

  static List<Long> ids(Collection<StockLevel> levels) {
    return levels.stream().map(level -> level.id).toList();
  }

  /** The rows of a query for an id and a sum, by that id. */
  static Map<Long, BigDecimal> sums(TypedQuery<Object[]> query) {
    Map<Long, BigDecimal> sums = new HashMap<>();
    for (Object[] row : query.getResultList()) sums.put((Long) row[0], (BigDecimal) row[1]);
    return sums;
  }
}
