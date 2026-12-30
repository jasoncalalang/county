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
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.Role;
import ph.com.ridgewell.county.domain.Wire;

/** What is read of the goods that are to come and of those that came (plan PI14). It locks nothing. */
@ApplicationScoped
public class ReceivingLists {
  private static final String ORDERED =
      "select o from PurchaseOrder o where o.tenantId = :tenant and o.status = :ordered";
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

  // The product is joined for what is tracked of it now; the line keeps what it was called.
  private static final String LINES =
      "select l, p, u.fractional from PurchaseOrderLine l"
          + " join ProductVariant v on v.tenantId = l.tenantId and v.id = l.variantId"
          + " join Product p on p.tenantId = v.tenantId and p.id = v.productId"
          + " join Unit u on u.tenantId = p.tenantId and u.id = p.unitId"
          + " where l.tenantId = :tenant and l.poId = :order order by l.id";

  private static final String RECEIPTS =
      "select r, u.displayName, b.ownerUserId from PurchaseReceipt r"
          + " join Business b on b.id = r.tenantId"
          + " join AppUser u on u.id = r.actorUserId"
          + " where r.tenantId = :tenant and r.poId = :order order by r.id";

  @Inject Tenants tenants;

  /** A page of what is ordered and not closed, by the day it is expected, those with none last. */
  @Transactional
  public Results.Page<Purchases.ReceivingRow, Paging.ReceivingKey> page(
      String subject, Paging.Request<Paging.ReceivingKey> request) {
    long tenant = tenants.caller(subject).tenantId();
    var after = request.after();
    var query =
        PurchaseOrder.getEntityManager()
            .createQuery(
                ORDERED
                    + after
                        .map(key -> key.expectedOn() == null ? AFTER_UNDATED : AFTER_DATED)
                        .orElse("")
                    + BY_DAY,
                PurchaseOrder.class)
            .setParameter("tenant", tenant)
            .setParameter("ordered", PurchaseRules.Status.ORDERED.wire())
            .setMaxResults(request.limit() + 1);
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

  private static List<Purchases.ReceivingRow> rows(long tenant, List<PurchaseOrder> orders) {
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
                    order.supplierName,
                    order.expectedOn,
                    progress(lines.get(order.id), received)))
        .toList();
  }

  private static PurchaseRules.Progress progress(
      List<PurchaseOrderLine> lines, Map<Long, BigDecimal> received) {
    return PurchaseRules.progress(
        lines.stream().map(line -> new Arrived(line.baseQuantity, of(line, received))).toList());
  }

  private static BigDecimal of(PurchaseOrderLine line, Map<Long, BigDecimal> received) {
    return received.getOrDefault(line.id, BigDecimal.ZERO);
  }

  /** What was received of each line of these purchase orders; one nothing came of is not in it. */
  static Map<Long, BigDecimal> received(long tenant, Collection<Long> orders) {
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
        .map(ReceivingLists::shown)
        .orElseThrow(Refusal::notFound);
  }

  private static Purchases.Receiving shown(PurchaseOrder order) {
    var received = received(order.tenantId, List.of(order.id));
    var lines =
        PurchaseOrderLine.getEntityManager()
            .createQuery(LINES, Object[].class)
            .setParameter("tenant", order.tenantId)
            .setParameter("order", order.id)
            .getResultList();
    return new Purchases.Receiving(
        order.id,
        order.number,
        Wire.parse(PurchaseRules.Status.class, order.status),
        order.supplierName,
        order.expectedOn,
        progress(lines.stream().map(row -> (PurchaseOrderLine) row[0]).toList(), received),
        lines.stream().map(row -> line(row, received)).toList(),
        receipts(order));
  }

  private static Purchases.ReceivingLine line(Object[] row, Map<Long, BigDecimal> received) {
    var line = (PurchaseOrderLine) row[0];
    var product = (Product) row[1];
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
        (Boolean) row[2],
        line.baseQuantity,
        came,
        PurchaseRules.outstanding(line.baseQuantity, came),
        product.stockTracked,
        product.lotsTracked);
  }

  /** What came for a purchase order, the first first, with who received it. */
  private static List<Purchases.Receipt> receipts(PurchaseOrder order) {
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
}
