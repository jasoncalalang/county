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
  @Inject OrderHistory history;
  @Inject OrderMinimums minimums;
  @Inject Pricing pricing;
  @Inject ResellerLinks links;
  @Inject Tenants tenants;

  public record Placement(boolean replay, Results.Order order) {}

  static LocalDate delivery(Business business, Instant now) {
    return delivery(business.cutoff, business.deliveryDays, now);
  }

  /** The delivery date of an order placed at {@code now}, in the business timezone. */
  static LocalDate delivery(LocalTime cutoff, Integer[] deliveryDays, Instant now) {
    Set<DayOfWeek> weekdays = new HashSet<>();
    for (Integer d : deliveryDays) weekdays.add(DayOfWeek.of(d));
    return DeliveryDates.compute(now, ZONE, cutoff, weekdays);
  }

  private static LocalDate date(String value) {
    try {
      return LocalDate.parse(value);
    } catch (DateTimeException | NullPointerException e) {
      throw Refusal.field("date", "Enter a date such as 2026-11-05");
    }
  }

  /** Per-product tier prices for a reseller, empty when the reseller has no tier. */
  private static Map<Long, BigDecimal> tierPrices(Reseller reseller) {
    if (reseller.priceTierId == null) return Map.of();
    Map<Long, BigDecimal> prices = new HashMap<>();
    for (ProductTierPrice p :
        ProductTierPrice.<ProductTierPrice>list(
            "tenantId = ?1 and priceTierId = ?2", reseller.tenantId, reseller.priceTierId))
      prices.put(p.productId, p.price);
    return prices;
  }

  @Transactional
  public Results.Catalog catalog(String token) {
    var reseller = links.resolve(token, NONE);
    Business business = Business.findById(reseller.tenantId);
    Map<Long, BigDecimal> tierPrices = tierPrices(reseller);
    LocalDate deliveryDate = delivery(business, Times.now(clock));
    List<Product> products =
        Product.list("tenantId = ?1 and active = true", Sort.by("id"), reseller.tenantId);
    Map<Long, BigDecimal> ordered =
        minimums.ordered(reseller, deliveryDate, products.stream().map(p -> p.id).toList());
    return new Results.Catalog(
        business.name,
        reseller.name,
        deliveryDate,
        business.cutoff,
        products.stream()
            .map(
                p ->
                    new Results.CatalogProduct(
                        p.id,
                        p.name,
                        p.unit,
                        tierPrices.getOrDefault(p.id, p.price),
                        p.minOrderQuantity,
                        ordered.getOrDefault(p.id, BigDecimal.ZERO)))
            .toList(),
        SalesOrder.<SalesOrder>find(
                "tenantId = ?1 and resellerId = ?2",
                Sort.descending("placedAt", "id"),
                reseller.tenantId,
                reseller.id)
            .range(0, 9)
            .list()
            .stream()
            .map(
                o ->
                    new Results.RecentOrder(
                        o.id,
                        o.number,
                        o.deliveryDate,
                        o.total,
                        o.currentStatus(),
                        o.placedAt))
            .toList());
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
    LocalDate deliveryDate = delivery(business, now);
    minimums.check(reseller, deliveryDate, priced);
    List<OrderLine> lines = new ArrayList<>();
    for (var p : priced.lines()) {
      var saved = new OrderLine();
      saved.tenantId = reseller.tenantId;
      saved.productId = p.product().id;
      saved.productName = p.product().name;
      saved.unit = p.product().unit;
      saved.quantity = p.quantity();
      saved.price = p.price();
      saved.total = p.total();
      lines.add(saved);
    }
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

  @Transactional
  public List<Results.OrderSummary> list(String subject, String date, String status) {
    StringBuilder query = new StringBuilder("tenantId = :tenant");
    Map<String, Object> params = new HashMap<>();
    params.put("tenant", tenants.of(subject).id);
    if (date != null) {
      query.append(" and deliveryDate = :date");
      params.put("date", date(date));
    }
    if (status != null) {
      query.append(" and status = :status");
      params.put("status", statusValue(status).wire());
    }
    long tenant = (Long) params.get("tenant");
    List<SalesOrder> found =
        SalesOrder.<SalesOrder>list(query.toString(), Sort.by("number"), params);
    if (found.isEmpty()) return List.of();
    List<Long> ids = found.stream().map(o -> o.id).toList();
    Map<Long, List<Results.OrderItem>> items = new HashMap<>();
    for (OrderLine l :
        OrderLine.<OrderLine>list(
            "tenantId = ?1 and orderId in ?2", Sort.by("orderId").and("id"), tenant, ids))
      items
          .computeIfAbsent(l.orderId, k -> new ArrayList<>())
          .add(new Results.OrderItem(l.productName, l.unit, l.quantity));
    Map<Long, String> names = resellerNames(tenant, found.stream().map(o -> o.resellerId).toList());
    return found.stream()
        .map(
            o ->
                new Results.OrderSummary(
                    o.id,
                    o.number,
                    o.resellerId,
                    names.get(o.resellerId),
                    o.placedAt,
                    o.deliveryDate,
                    o.currentStatus(),
                    o.total,
                    o.paid,
                    o.note,
                    items.getOrDefault(o.id, List.of())))
        .toList();
  }

  Map<Long, String> resellerNames(long tenant, Collection<Long> ids) {
    Map<Long, String> names = new HashMap<>();
    for (Reseller r :
        Reseller.<Reseller>list("tenantId = ?1 and id in ?2", tenant, new HashSet<>(ids)))
      names.put(r.id, r.name);
    return names;
  }

  private static OrderRules.Status statusValue(String value) {
    return Wire.exact(OrderRules.Status.class, value)
        .orElseThrow(
            () -> Refusal.field("status", "Use placed, confirmed, delivered or cancelled"));
  }

  @Transactional
  public Results.ProductionRun production(String subject, String date) {
    LocalDate delivery = date(date);
    long tenant = tenants.of(subject).id;
    var lines =
        OrderLine.getEntityManager()
            .createQuery(
                "select l.productId, p.name, l.unit, sum(l.quantity), count(distinct o.id)"
                    + " from OrderLine l"
                    + " join SalesOrder o on o.id = l.orderId and o.tenantId = l.tenantId"
                    + " join Product p on p.tenantId = l.tenantId and p.id = l.productId"
                    + " where o.tenantId = ?1 and o.deliveryDate = ?2 and o.status = ?3"
                    + " group by l.productId, p.name, l.unit order by l.productId",
                Object[].class)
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
                        (String) r[2],
                        (BigDecimal) r[3],
                        ((Number) r[4]).longValue()))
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
                        l.productId, l.productName, l.unit, l.quantity, l.price, l.total))
            .toList(),
        events);
  }
}
