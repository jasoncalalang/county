package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.NONE;
import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import io.quarkus.panache.common.Sort;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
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

  @Inject Clock clock;
  @Inject DeliverySchedule schedule;
  @Inject OrderHistory history;
  @Inject OrderMinimums minimums;
  @Inject OrderWindows windows;
  @Inject Pricing pricing;
  @Inject ResellerLinks links;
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
    Instant now = Times.now(clock);
    windows.check(business, now);
    LocalDate deliveryDate = schedule.of(business, reseller, now).dateFor(now, ZONE);
    minimums.check(reseller, deliveryDate, priced);
    var lines =
        priced.lines().stream().map(p -> LineCapture.placed(reseller.tenantId, p)).toList();
    var order = new SalesOrder();
    order.tenantId = reseller.tenantId;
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
  public Results.Order get(String subject, long id) {
    return ownerView(order(tenants.of(subject).id, id, null, NONE));
  }

  Map<Long, String> resellerNames(long tenant, Collection<Long> ids) {
    Map<Long, String> names = new HashMap<>();
    for (Reseller r :
        Reseller.<Reseller>list("tenantId = ?1 and id in ?2", tenant, new HashSet<>(ids)))
      names.put(r.id, r.name);
    return names;
  }

  /** Whether the base unit of an order line's product took fractions when it was ordered. */
  private static final String IN_FRACTIONS =
      "case when l.contains = 1 then l.fractional else u.fractional end";

  private static final String TO_MAKE =
      "select l.productId, p.name, v.id, v.label,"
          + " case when "
          + IN_FRACTIONS
          + " = u.fractional then u.name else max(l.baseUnitName) end,"
          + " sum(l.baseQuantity), count(distinct o.id)"
          + " from OrderLine l"
          + " join SalesOrder o on o.id = l.orderId and o.tenantId = l.tenantId"
          + " join Product p on p.tenantId = l.tenantId and p.id = l.productId"
          + " join SellingUnit s on s.tenantId = l.tenantId and s.id = l.sellingUnitId"
          + " join ProductVariant v on v.tenantId = s.tenantId and v.id = s.variantId"
          + Unit.OF_PRODUCT
          + " where o.tenantId = ?1 and o.deliveryDate = ?2 and o.status = ?3"
          + " group by l.productId, p.name, v.id, v.label, u.name, u.fractional, "
          + IN_FRACTIONS
          + " order by l.productId, v.id, "
          + IN_FRACTIONS;

  /**
   * What to make for a date: one row per variant, under its label of today and in its product's base
   * unit under that unit's name of today. Lines whose base unit took fractions where the product's
   * does not, or the other way round, are a row of their own under the name they kept, so kg is
   * never added to packs.
   */
  @Transactional
  public Results.ProductionRun production(String subject, String date) {
    LocalDate delivery = date(date);
    long tenant = tenants.of(subject).id;
    var lines =
        OrderLine.getEntityManager()
            .createQuery(TO_MAKE, Object[].class)
            .setParameter(1, tenant)
            .setParameter(2, delivery)
            .setParameter(3, OrderRules.Status.CONFIRMED.wire())
            .getResultList()
            .stream()
            .map(
                r ->
                    new Results.ProductionLine(
                        (Long) r[0],
                        (String) r[1],
                        (Long) r[2],
                        (String) r[3],
                        (String) r[4],
                        (BigDecimal) r[5],
                        ((Number) r[6]).longValue()))
            .toList();
    long unconfirmed =
        SalesOrder.count(
            "tenantId = ?1 and deliveryDate = ?2 and status = ?3",
            tenant,
            delivery,
            OrderRules.Status.PLACED.wire());
    return new Results.ProductionRun(delivery, lines, unconfirmed);
  }

  SalesOrder order(long tenant, long id, Long reseller, LockModeType lock) {
    return SalesOrder.inTenant(tenant, id, reseller, lock)
        .orElseThrow(Refusal::notFound);
  }

  private static List<OrderLine> lines(SalesOrder o) {
    return OrderLine.list("tenantId = ?1 and orderId = ?2", Sort.by("id"), o.tenantId, o.id);
  }

  /** An order as the owner sees it, with its history. */
  Results.Order ownerView(SalesOrder o) {
    return view(o, lines(o), history.forOwner(o));
  }

  /** An order as its reseller sees it: the history names the business, never the owner. */
  Results.Order resellerView(SalesOrder o) {
    return view(o, lines(o), history.forReseller(o));
  }

  Results.Order view(SalesOrder o, List<OrderLine> lines) {
    return view(o, lines, List.of());
  }

  private Results.Order view(
      SalesOrder o, List<OrderLine> lines, List<Results.OrderEvent> events) {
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
        o.paid,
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
