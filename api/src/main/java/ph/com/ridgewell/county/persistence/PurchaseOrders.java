package ph.com.ridgewell.county.persistence;

import static ph.com.ridgewell.county.domain.Refusal.within;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.PurchaseRules;
import ph.com.ridgewell.county.domain.Purchases;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Wire;

/**
 * What the business orders of its suppliers (plan PI14), one method for each thing done to a
 * purchase order.
 *
 * <p>Locks follow ADR 0013 and ADR 0015. Create: the business for writing, which has the key and the
 * number, then the products of the lines, shared, by ascending id; the purchase order it inserts is
 * not a lock target. Edit: the products of the new lines, shared, by ascending id, then the purchase
 * order. Order, close and cancel: the purchase order alone.
 */
@ApplicationScoped
public class PurchaseOrders {
  /** The purchase order of a request, written now or, for a replay, when its key was first used. */
  public record Outcome(boolean replay, Purchases.Order order) {}

  /** Why nothing is ordered of a supplier. */
  private static final String RETIRED = "This supplier is retired";

  @Inject AuditLog auditLog;
  @Inject Branches branches;
  @Inject Clock clock;
  @Inject PurchaseLists lists;
  @Inject ReceivingLists receiving;
  @Inject Tenants tenants;

  /**
   * Writes down a draft for a branch, with the next number; one that is refused uses none. A key
   * that was used answers with the purchase order as it is now, whatever the request says: the
   * draft may have been changed since, and a replay says what is stored, not that this was saved.
   */
  @Transactional
  public Outcome create(
      String subject, Requests.NamedBranch branch, Purchases.Draft draft, UUID idempotencyKey) {
    var caller = tenants.caller(subject);
    long tenant = caller.tenantId();
    var business = tenants.locked(caller);
    var spent = byKey(tenant, idempotencyKey);
    if (spent.isPresent()) return new Outcome(true, lists.stored(spent.get()));
    var at = branches.joined(tenant, branch);
    var goods = PurchaseGoods.held(tenant, draft.lines());
    // Read after the locks: a request that waited acts when it got them.
    Instant now = Times.now(clock);
    var order = new PurchaseOrder();
    order.tenantId = tenant;
    order.branchId = at.id;
    order.createdByUserId = caller.userId();
    order.createdAt = now;
    order.idempotencyKey = idempotencyKey;
    var lines = write(order, draft, goods, now);
    order.number = business.nextPurchaseNumber++;
    order.persist();
    persist(order, lines);
    PurchaseOrder.flush();
    auditLog.recordAt(
        order.branchId,
        caller,
        now,
        Audit.Action.PURCHASE_ORDER_CREATED,
        Audit.Target.purchaseOrder(order.id),
        List.of());
    return new Outcome(false, lists.stored(order));
  }

  /**
   * Replaces the whole of a draft, its lines captured as the catalog calls them now. The revision
   * moves on, so that a screen that shows the draft from before cannot order this one.
   */
  @Transactional
  public Purchases.Order edit(String subject, long id, Purchases.Draft draft) {
    var caller = tenants.caller(subject);
    // Before the purchase order, as a lock target of ADR 0015 comes after the canonical four.
    var goods = PurchaseGoods.held(caller.tenantId(), draft.lines());
    var order = held(caller, id);
    moved(order, PurchaseRules::edited);
    Instant now = Times.now(clock);
    var lines = write(order, draft, goods, now);
    order.revision++;
    PurchaseOrderLine.delete("tenantId = ?1 and poId = ?2", order.tenantId, order.id);
    persist(order, lines);
    return recorded(caller, now, Audit.Action.PURCHASE_ORDER_UPDATED, order);
  }

  /** Writes what a draft says to a purchase order, and answers its lines as they are stored. */
  private static List<PurchaseOrderLine> write(
      PurchaseOrder order, Purchases.Draft draft, PurchaseGoods goods, Instant now) {
    var supplier = supplier(order.tenantId, draft.supplierId());
    var lines = goods.captured();
    var expectedOn =
        within("expectedOn", () -> PurchaseRules.expected(draft.expectedOn(), Quotes.today(now)));
    order.total = total(lines);
    order.supplierId = supplier.id;
    order.expectedOn = expectedOn;
    order.note = draft.note() == null ? "" : draft.note().trim();
    return lines;
  }

  private static void persist(PurchaseOrder order, List<PurchaseOrderLine> lines) {
    for (var line : lines) {
      line.poId = order.id;
      line.persist();
    }
  }

  /**
   * Orders the draft the owner's screen showed, which its revision names, and keeps what the
   * supplier is called now. Its lines keep what the last save of the draft captured.
   */
  @Transactional
  public Purchases.Order order(String subject, long id, int revision) {
    var caller = tenants.caller(subject);
    var order = held(caller, id);
    var status = moved(order, PurchaseRules::ordered);
    if (order.revision != revision)
      throw Refusal.conflict("This draft was changed: check it before ordering");
    Supplier supplier = Supplier.findById(order.supplierId);
    if (!supplier.active) throw Refusal.conflict(RETIRED);
    Instant now = Times.now(clock);
    order.status = status.wire();
    order.supplierName = supplier.name;
    order.orderedByUserId = caller.userId();
    order.orderedAt = now;
    return recorded(caller, now, Audit.Action.PURCHASE_ORDER_ORDERED, order);
  }

  /** Closes an ordered one: nothing more is to come. */
  @Transactional
  public Purchases.Order close(String subject, long id) {
    var caller = tenants.caller(subject);
    var order = held(caller, id);
    var status = moved(order, PurchaseRules::closed);
    return ended(caller, status, Audit.Action.PURCHASE_ORDER_CLOSED, order);
  }

  /**
   * Cancels a draft or an ordered one of which nothing came; it stays in the list, and its number is
   * not used again. What came is read under the lock every receipt is written under.
   */
  @Transactional
  public Purchases.Order cancel(String subject, long id) {
    var caller = tenants.caller(subject);
    var order = held(caller, id);
    boolean anyReceived = !receiving.received(order.tenantId, List.of(order.id)).isEmpty();
    var status = moved(order, current -> PurchaseRules.cancelled(current, anyReceived));
    return ended(caller, status, Audit.Action.PURCHASE_ORDER_CANCELLED, order);
  }

  /** The purchase order, locked for writing: whatever is done to one waits for the last. */
  PurchaseOrder held(Caller caller, long id) {
    return PurchaseOrder.inTenant(caller.tenantId(), id, LockModeType.PESSIMISTIC_WRITE)
        .orElseThrow(Refusal::notFound);
  }

  /** What an action makes of a purchase order, or its refusal. */
  PurchaseRules.Status moved(PurchaseOrder order, UnaryOperator<PurchaseRules.Status> action) {
    try {
      return action.apply(Wire.parse(PurchaseRules.Status.class, order.status));
    } catch (IllegalArgumentException e) {
      throw Refusal.conflict(e.getMessage());
    }
  }

  /** Closed or cancelled, by whom and when. */
  private Purchases.Order ended(
      Caller caller, PurchaseRules.Status status, Audit.Action action, PurchaseOrder order) {
    Instant now = Times.now(clock);
    end(order, status, caller, now);
    return recorded(caller, now, action, order);
  }

  /** Writes to a held purchase order that this caller is done with it, whatever it was done by. */
  void end(PurchaseOrder order, PurchaseRules.Status status, Caller caller, Instant now) {
    order.status = status.wire();
    order.closedByUserId = caller.userId();
    order.closedAt = now;
  }

  /** Writes what was done to a purchase order, records it, and answers what is stored. */
  private Purchases.Order recorded(
      Caller caller, Instant at, Audit.Action action, PurchaseOrder order) {
    PurchaseOrder.flush();
    auditLog.record(caller, at, action, Audit.Target.purchaseOrder(order.id), List.of());
    return lists.stored(order);
  }

  /** The purchase order a key was used for, read under the business that every new one holds. */
  private static Optional<PurchaseOrder> byKey(long tenant, UUID key) {
    return PurchaseOrder.find("tenantId = ?1 and idempotencyKey = ?2", tenant, key)
        .firstResultOptional();
  }

  /** A supplier of the business that a draft may name. */
  private static Supplier supplier(long tenant, long id) {
    var supplier =
        Supplier.<Supplier>find("tenantId = ?1 and id = ?2", tenant, id)
            .firstResultOptional()
            .orElseThrow(Refusal::notFound);
    if (!supplier.active) throw Refusal.field("supplierId", RETIRED);
    return supplier;
  }

  private static BigDecimal total(List<PurchaseOrderLine> lines) {
    return within(
        "lines", () -> PurchaseRules.total(lines.stream().map(line -> line.total).toList()));
  }
}
