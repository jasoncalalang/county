package ph.com.ridgewell.county.persistence;

import static ph.com.ridgewell.county.domain.Refusal.within;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.PurchaseRules;
import ph.com.ridgewell.county.domain.Purchases;
import ph.com.ridgewell.county.domain.Refusal;

/**
 * What the business orders of its suppliers (plan PI14), one method for each thing done to a
 * purchase order.
 *
 * <p>Locks follow ADR 0013 and ADR 0015. Create: the business for writing, which has the key and the
 * number, then the products of the lines, shared, by ascending id; the purchase order it inserts is not a
 * lock target.
 */
@ApplicationScoped
public class PurchaseOrders {
  /** The purchase order of a request, written now or, for a replay, when its key was first used. */
  public record Outcome(boolean replay, Purchases.Order order) {}

  @Inject AuditLog auditLog;
  @Inject Clock clock;
  @Inject Tenants tenants;

  /**
   * Writes down a draft, with the next number; one that is refused uses none. A key that was used
   * answers with the purchase order as it is now, whatever the request says: the draft may have
   * been changed since, and a replay says what is stored, not that this was saved.
   */
  @Transactional
  public Outcome create(String subject, Purchases.Draft draft, UUID idempotencyKey) {
    var caller = tenants.caller(subject);
    long tenant = caller.tenantId();
    var business = tenants.locked(caller);
    var spent = byKey(tenant, idempotencyKey);
    if (spent.isPresent()) return new Outcome(true, stored(spent.get()));
    var supplier = supplier(tenant, draft.supplierId());
    var goods = PurchaseGoods.held(tenant, draft.lines());
    // Read after the locks: a request that waited acts when it got them.
    Instant now = Times.now(clock);
    var lines = goods.captured();
    var order = new PurchaseOrder();
    order.tenantId = tenant;
    order.supplierId = supplier.id;
    order.expectedOn =
        within(
            "expectedOn", () -> PurchaseRules.expected(draft.expectedOn(), Quotes.today(now)));
    order.note = draft.note() == null ? "" : draft.note().trim();
    order.total = total(lines);
    order.createdByUserId = caller.userId();
    order.createdAt = now;
    order.idempotencyKey = idempotencyKey;
    order.number = business.nextPurchaseNumber++;
    order.persist();
    for (var line : lines) {
      line.poId = order.id;
      line.persist();
    }
    PurchaseOrder.flush();
    auditLog.record(
        caller,
        now,
        Audit.Action.PURCHASE_ORDER_CREATED,
        Audit.Target.purchaseOrder(order.id),
        List.of());
    return new Outcome(false, PurchaseLists.order(order, supplier.name, lines));
  }

  /** The purchase order a key was used for, read under the business that every new one holds. */
  private static Optional<PurchaseOrder> byKey(long tenant, UUID key) {
    return PurchaseOrder.find("tenantId = ?1 and idempotencyKey = ?2", tenant, key)
        .firstResultOptional();
  }

  private static Purchases.Order stored(PurchaseOrder order) {
    return PurchaseLists.order(
        order,
        Supplier.<Supplier>findById(order.supplierId).name,
        PurchaseOrderLine.list(
            "tenantId = ?1 and poId = ?2 order by id", order.tenantId, order.id));
  }

  /** A supplier of the business that a draft may name. */
  private static Supplier supplier(long tenant, long id) {
    var supplier =
        Supplier.<Supplier>find("tenantId = ?1 and id = ?2", tenant, id)
            .firstResultOptional()
            .orElseThrow(Refusal::notFound);
    if (!supplier.active) throw Refusal.field("supplierId", "This supplier is retired");
    return supplier;
  }

  private static BigDecimal total(List<PurchaseOrderLine> lines) {
    return within(
        "lines", () -> PurchaseRules.total(lines.stream().map(line -> line.total).toList()));
  }
}
