package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.domain.PurchaseRules;
import ph.com.ridgewell.county.domain.PurchaseRules.Arrived;
import ph.com.ridgewell.county.domain.Purchases;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.Role;
import ph.com.ridgewell.county.domain.Wire;

/** What is read of the goods that are to come and of those that came (plan PI14). It locks nothing. */
@ApplicationScoped
public class ReceivingLists {
  private static final String ORDERED =
      "select o from PurchaseOrder o where o.tenantId = :tenant and o.status = :status";
  private static final String AFTER_DATED =
      " and (o.expectedOn > :keyDay or o.expectedOn = :keyDay and o.number > :keyNumber"
          + " or o.expectedOn is null)";
  private static final String AFTER_UNDATED =
      " and o.expectedOn is null and o.number > :keyNumber";
  private static final String BY_DAY = " order by o.expectedOn asc nulls last, o.number";

  private static final String RECEIVED =
      "select r.poLineId, sum(r.baseQuantity) from PurchaseReceiptLine r"
          + " join PurchaseOrderLine l on l.tenantId = r.tenantId and l.id = r.poLineId"
          + " where r.tenantId = :tenant and l.poId in :orders group by r.poLineId";

  private static final String RECEIPTS =
      "select r, u.displayName, b.ownerUserId from PurchaseReceipt r"
          + " join Business b on b.id = r.tenantId"
          + " join AppUser u on u.id = r.actorUserId"
          + " where r.tenantId = :tenant and r.poId = :order order by r.id";

  private static final String SOURCES =
      "select r.id, o from PurchaseReceipt r"
          + " join PurchaseOrder o on o.tenantId = r.tenantId and o.id = r.poId"
          + " where r.tenantId = :tenant and r.id in :receipts";

  private static final String TO_COME =
      "select h.id, l.baseQuantity, (select coalesce(sum(r.baseQuantity), 0)"
          + " from PurchaseReceiptLine r where r.tenantId = l.tenantId and r.poLineId = l.id)"
          + " from PurchaseOrderLine l"
          + " join PurchaseOrder o on o.tenantId = l.tenantId and o.id = l.poId"
          + " join StockLevel h on h.tenantId = l.tenantId and h.variantId = l.variantId"
          + " and h.branchId = o.branchId"
          + " where l.tenantId = :tenant and h.id in :levels and o.status = :status";

  @Inject Branches branches;
  @Inject OrderedLines ordered;
  @Inject Tenants tenants;

  /**
   * A page of what is ordered and not closed, for the branch named or for every open one, by the day
   * it is expected, those with none last.
   */
  @Transactional
  public Results.Page<Purchases.ReceivingRow, Paging.ReceivingKey> page(
      String subject, Requests.NamedBranch named, Paging.Request<Paging.ReceivingKey> request) {
    long tenant = tenants.caller(subject).tenantId();
    var at = branches.list(tenant, named);
    var after = request.after();
    var query =
        PurchaseOrder.getEntityManager()
            .createQuery(
                ORDERED
                    + at.on("o.branchId")
                    + after
                        .map(key -> key.expectedOn() == null ? AFTER_UNDATED : AFTER_DATED)
                        .orElse("")
                    + BY_DAY,
                PurchaseOrder.class)
            .setParameter("tenant", tenant)
            .setParameter("status", PurchaseRules.Status.ORDERED.wire())
            .setMaxResults(request.limit() + 1);
    at.bind(query);
    after.ifPresent(
        key -> {
          query.setParameter("keyNumber", key.number());
          if (key.expectedOn() != null) query.setParameter("keyDay", key.expectedOn());
        });
    return Paging.page(
        query.getResultList(),
        request.limit(),
        page -> rows(tenant, page),
        last -> new Paging.ReceivingKey(last.expectedOn, last.number));
  }

  private List<Purchases.ReceivingRow> rows(long tenant, List<PurchaseOrder> orders) {
    var ids = orders.stream().map(order -> order.id).toList();
    var received = received(tenant, ids);
    var lines =
        PurchaseOrderLine.<PurchaseOrderLine>list("tenantId = ?1 and poId in ?2", tenant, ids)
            .stream()
            .collect(Collectors.groupingBy(line -> line.poId));
    return orders.stream()
        .map(
            order ->
                new Purchases.ReceivingRow(
                    order.id,
                    order.number,
                    order.branchId,
                    order.supplierName,
                    order.expectedOn,
                    progress(lines.get(order.id), received)))
        .toList();
  }

  /** Whether nothing more is to come of a purchase order, with what this transaction received. */
  boolean complete(PurchaseOrder order) {
    List<PurchaseOrderLine> lines =
        PurchaseOrderLine.list("tenantId = ?1 and poId = ?2", order.tenantId, order.id);
    return progress(lines, received(order.tenantId, List.of(order.id)))
        == PurchaseRules.Progress.FULLY;
  }

  /** How much of these lines came, by what was received of each. */
  static PurchaseRules.Progress progress(
      List<PurchaseOrderLine> lines, Map<Long, BigDecimal> received) {
    return PurchaseRules.progress(
        lines.stream().map(line -> new Arrived(line.baseQuantity, of(line, received))).toList());
  }

  /** What came of a line. */
  static BigDecimal of(PurchaseOrderLine line, Map<Long, BigDecimal> received) {
    return received.getOrDefault(line.id, BigDecimal.ZERO);
  }

  /** What was received of each line of these purchase orders; one nothing came of is not in it. */
  Map<Long, BigDecimal> received(long tenant, Collection<Long> orders) {
    return StockLevels.sums(
        PurchaseReceiptLine.getEntityManager()
            .createQuery(RECEIVED, Object[].class)
            .setParameter("tenant", tenant)
            .setParameter("orders", orders));
  }

  /**
   * An ordered purchase order of the business or a closed one, with what came of it. A draft and a
   * cancelled one are the owner's to see: nothing is to come of them.
   */
  @Transactional
  public Purchases.Receiving one(String subject, long id) {
    return PurchaseOrder.inTenant(tenants.caller(subject).tenantId(), id, LockModeType.NONE)
        .filter(
            order ->
                switch (Wire.parse(PurchaseRules.Status.class, order.status)) {
                  case ORDERED, CLOSED -> true;
                  case DRAFT, CANCELLED -> false;
                })
        .map(this::shown)
        .orElseThrow(Refusal::notFound);
  }

  /** A purchase order with what came of it by now. */
  Purchases.Receiving shown(PurchaseOrder order) {
    var received = received(order.tenantId, List.of(order.id));
    var goods = ordered.of(order);
    return new Purchases.Receiving(
        order.id,
        order.number,
        order.branchId,
        Wire.parse(PurchaseRules.Status.class, order.status),
        order.supplierName,
        order.expectedOn,
        progress(goods.stream().map(OrderedGoods::line).toList(), received),
        goods.stream().map(each -> line(each, received)).toList(),
        receipts(order));
  }

  private static Purchases.ReceivingLine line(
      OrderedGoods goods, Map<Long, BigDecimal> received) {
    var line = goods.line();
    var product = goods.product();
    var came = of(line, received);
    return new Purchases.ReceivingLine(
        line.id,
        line.variantId,
        product.id,
        line.productName,
        line.variantLabel,
        line.unitName,
        line.contains,
        line.baseUnitName,
        goods.fractional(),
        line.baseQuantity,
        came,
        PurchaseRules.outstanding(line.baseQuantity, came),
        product.stockTracked,
        product.lotsTracked);
  }

  /** What came for a purchase order, oldest first, with who received it. */
  List<Purchases.Receipt> receipts(PurchaseOrder order) {
    var receipts =
        PurchaseReceipt.getEntityManager()
            .createQuery(RECEIPTS, Object[].class)
            .setParameter("tenant", order.tenantId)
            .setParameter("order", order.id)
            .getResultList();
    var lines =
        PurchaseReceiptLine.<PurchaseReceiptLine>list(
                "tenantId = ?1 and receiptId in ?2 order by id",
                order.tenantId,
                receipts.stream().map(row -> ((PurchaseReceipt) row[0]).id).toList())
            .stream()
            .collect(Collectors.groupingBy(line -> line.receiptId));
    return receipts.stream()
        .map(
            row -> {
              var receipt = (PurchaseReceipt) row[0];
              return new Purchases.Receipt(
                  receipt.id,
                  receipt.at,
                  receipt.reference,
                  (String) row[1],
                  receipt.actorUserId == (Long) row[2] ? Role.OWNER : Role.STAFF,
                  lines.get(receipt.id).stream()
                      .map(
                          line ->
                              new Purchases.ReceiptLine(
                                  line.poLineId,
                                  line.baseQuantity,
                                  line.lotCode,
                                  line.expiresOn))
                      .toList());
            })
        .toList();
  }

  /** Which purchase order each of these receipts of the business is of, by the receipt's id. */
  Map<Long, Purchases.Source> sources(long tenant, Collection<Long> receipts) {
    return PurchaseReceipt.getEntityManager()
        .createQuery(SOURCES, Object[].class)
        .setParameter("tenant", tenant)
        .setParameter("receipts", receipts)
        .getResultStream()
        .collect(Collectors.toMap(row -> (Long) row[0], row -> source((PurchaseOrder) row[1])));
  }

  private static Purchases.Source source(PurchaseOrder order) {
    return new Purchases.Source(order.id, order.number, order.supplierName);
  }

  /**
   * What is still to come to each of these levels, by its id, on the ordered purchase orders of its
   * branch, in the base unit; one nothing is to come to is not in it. More than was ordered of one
   * line takes nothing off another.
   */
  Map<Long, BigDecimal> onOrder(long tenant, Collection<StockLevel> levels) {
    return PurchaseOrderLine.getEntityManager()
        .createQuery(TO_COME, Object[].class)
        .setParameter("tenant", tenant)
        .setParameter("levels", StockLevels.ids(levels))
        .setParameter("status", PurchaseRules.Status.ORDERED.wire())
        .getResultStream()
        .collect(
            Collectors.toMap(
                row -> (Long) row[0],
                row -> PurchaseRules.outstanding((BigDecimal) row[1], (BigDecimal) row[2]),
                BigDecimal::add));
  }
}
