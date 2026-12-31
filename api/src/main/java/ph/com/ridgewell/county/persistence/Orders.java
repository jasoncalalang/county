package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.NONE;
import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import io.quarkus.panache.common.Sort;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import java.time.*;
import java.util.*;
import ph.com.ridgewell.county.domain.*;

/**
 * Ordering. Lock order, everywhere: reseller, then business, then products by ascending id,
 * then the order (ADR 0013). Rows outside those four come after them, in the order the lock note
 * of api/README.md lists (ADR 0015).
 */
@ApplicationScoped
public class Orders {
  static final ZoneId ZONE = ZoneId.of("Asia/Manila");

  @Inject Branches branches;
  @Inject Clock clock;
  @Inject DeliverySchedule schedule;
  @Inject OrderHistory history;
  @Inject OrderMinimums minimums;
  @Inject OrderWindows windows;
  @Inject PaymentLists payments;
  @Inject Pricing pricing;
  @Inject Receivables receivables;
  @Inject ResellerLinks links;
  @Inject StockGate stock;
  @Inject Tenants tenants;

  public record Placement(boolean replay, Results.Order order) {}

  static LocalDate date(String value) {
    try {
      return LocalDate.parse(value);
    } catch (DateTimeException | NullPointerException e) {
      throw Refusal.field("date", "Enter a date such as 2026-11-05");
    }
  }

  @Transactional
  public Results.Order getPublic(String token, long id) {
    var reseller = links.resolve(token, NONE);
    return resellerView(order(reseller.tenantId, id, reseller.id, NONE));
  }

  @Transactional
  public Placement place(
      String token, List<Requests.Line> submitted, String note, UUID idempotencyKey) {
    var reseller = links.resolve(token, PESSIMISTIC_WRITE);
    // The business lock serializes numbering and the idempotency check for this business.
    Business business = Business.findById(reseller.tenantId, PESSIMISTIC_WRITE);
    var existing =
        SalesOrder.<SalesOrder>find(
                "tenantId = ?1 and idempotencyKey = ?2",
                reseller.tenantId,
                idempotencyKey)
            .singleResultOptional();
    if (existing.isPresent()) {
      // A key used by another reseller of this business must not reveal that order.
      if (existing.get().resellerId != reseller.id)
        throw Refusal.conflict("Idempotency key already used");
      return new Placement(true, resellerView(existing.get()));
    }
    var priced = pricing.price(reseller, submitted);
    var held = stock.hold(reseller, priced);
    Instant now = Times.now(clock);
    windows.check(business, now);
    LocalDate deliveryDate =
        schedule.of(branches.of(reseller), reseller, now).dateFor(now, ZONE);
    minimums.check(reseller, deliveryDate, priced);
    stock.check(held, Quotes.today(now));
    var lines =
        priced.lines().stream().map(p -> LineCapture.placed(reseller.tenantId, p)).toList();
    var order = new SalesOrder();
    order.tenantId = reseller.tenantId;
    order.branchId = reseller.branchId;
    order.resellerId = reseller.id;
    order.number = business.nextOrderNumber++;
    order.placedAt = now;
    order.deliveryDate = deliveryDate;
    order.total = priced.total();
    order.note = note == null ? "" : note;
    order.idempotencyKey = idempotencyKey;
    order.persist();
    for (var line : lines) {
      line.orderId = order.id;
      line.persist();
    }
    reseller.hasOrdered = true;
    reseller.status = ResellerStatus.ACTIVE.wire();
    SalesOrder.flush();
    return new Placement(false, view(order, lines));
  }

  @Transactional
  public OwnerOrder get(String subject, long id) {
    return ownerView(order(tenants.of(subject).id, id, null, NONE));
  }

  Map<Long, String> resellerNames(long tenant, Collection<Long> ids) {
    Map<Long, String> names = new HashMap<>();
    for (Reseller r :
        Reseller.<Reseller>list("tenantId = ?1 and id in ?2", tenant, new HashSet<>(ids)))
      names.put(r.id, r.name);
    return names;
  }

  SalesOrder order(long tenant, long id, Long reseller, LockModeType lock) {
    return SalesOrder.inTenant(tenant, id, reseller, lock)
        .orElseThrow(Refusal::notFound);
  }

  private static List<OrderLine> lines(SalesOrder o) {
    return OrderLine.list("tenantId = ?1 and orderId = ?2", Sort.by("id"), o.tenantId, o.id);
  }

  /** An order as the owner sees it, with its history. */
  OwnerOrder ownerView(SalesOrder o) {
    var money = receivables.of(o);
    return new OwnerOrder(
        view(o, lines(o), history.forOwner(o), money), o.branchId, money, payments.ofOrder(o));
  }

  /** An order as its reseller sees it: the history names the business, never the owner. */
  Results.Order resellerView(SalesOrder o) {
    return view(o, lines(o), history.forReseller(o), receivables.of(o));
  }

  Results.Order view(SalesOrder o, List<OrderLine> lines) {
    return view(o, lines, List.of(), receivables.of(o));
  }

  /** Paid is that nothing is owed, or that it was marked so before payments were recorded. */
  private Results.Order view(
      SalesOrder o,
      List<OrderLine> lines,
      List<Results.OrderEvent> events,
      PaymentRecords.OrderMoney money) {
    return new Results.Order(
        o.id,
        o.resellerId,
        resellerNames(o.tenantId, List.of(o.resellerId)).get(o.resellerId),
        o.number,
        o.placedAt,
        o.deliveryDate,
        o.currentStatus(),
        o.total,
        o.note,
        o.paid || money.state() == PaymentRules.State.PAID,
        o.confirmedAt,
        o.deliveredAt,
        o.cancelledAt,
        o.paidAt,
        lines.stream()
            .map(
                l ->
                    new Results.OrderLine(
                        l.sellingUnitId,
                        l.productId,
                        l.productName,
                        l.variantLabel,
                        l.unitName,
                        l.fractional,
                        l.quantity,
                        l.price,
                        l.total))
            .toList(),
        events);
  }
}
