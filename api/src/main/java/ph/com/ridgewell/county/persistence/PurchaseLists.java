package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.domain.PurchaseRules;
import ph.com.ridgewell.county.domain.Purchases;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.Role;
import ph.com.ridgewell.county.domain.Wire;

/** What is read of the suppliers and of what is ordered of them (plan PI14). It locks nothing. */
@ApplicationScoped
public class PurchaseLists {
  private static final String ORDERS =
      "select o, s.name from PurchaseOrder o"
          + " join Supplier s on s.tenantId = o.tenantId and s.id = o.supplierId"
          + " where o.tenantId = :tenant";

  /** The purchase order {@code o} of a line {@code l}, agreed with the supplier. */
  private static final String LAST_LINES =
      "select l from PurchaseOrderLine l"
          + " join PurchaseOrder o on o.tenantId = l.tenantId and o.id = l.poId"
          + " where l.tenantId = :tenant and o.supplierId = :supplier and o.status in :agreed"
          + " and o.number = (select max(n.number) from PurchaseOrderLine m"
          + " join PurchaseOrder n on n.tenantId = m.tenantId and n.id = m.poId"
          + " where m.tenantId = :tenant and m.variantId = l.variantId"
          + " and n.supplierId = :supplier and n.status in :agreed)"
          + " order by o.number desc, l.id";

  private static final int MAX_LAST_LINES = 200;

  @Inject ReceivingLists receiving;
  @Inject Tenants tenants;

  /** Every supplier of the business, retired ones too, by name; there are few enough for one list. */
  @Transactional
  public List<Purchases.Supplier> suppliers(String subject) {
    return Supplier.<Supplier>list(
            "tenantId = ?1 order by lower(name), id", tenants.caller(subject).tenantId())
        .stream()
        .map(PurchaseLists::supplier)
        .toList();
  }

  static Purchases.Supplier supplier(Supplier s) {
    return new Purchases.Supplier(
        s.id, s.name, s.contactName, s.mobile, s.email, s.address, s.note, s.active);
  }

  /**
   * How each variant was last bought of a supplier: its line on the newest purchase order that is
   * ordered or closed now, newest first. What a draft says was not agreed, nor was what was
   * cancelled.
   */
  @Transactional
  public List<Purchases.LastLine> lastLines(String subject, long supplier) {
    long tenant = tenants.caller(subject).tenantId();
    if (Supplier.count("tenantId = ?1 and id = ?2", tenant, supplier) == 0)
      throw Refusal.notFound();
    return PurchaseOrderLine.getEntityManager()
        .createQuery(LAST_LINES, PurchaseOrderLine.class)
        .setParameter("tenant", tenant)
        .setParameter("supplier", supplier)
        .setParameter(
            "agreed",
            List.of(PurchaseRules.Status.ORDERED.wire(), PurchaseRules.Status.CLOSED.wire()))
        .setMaxResults(MAX_LAST_LINES)
        .getResultStream()
        .map(l -> new Purchases.LastLine(l.variantId, l.unitId, l.unitName, l.contains, l.cost))
        .toList();
  }

  /** A page of the business's purchase orders, of one status or of all when it is null. */
  @Transactional
  public Results.Page<Purchases.OrderRow, Paging.PurchaseKey> page(
      String subject, String status, Paging.Request<Paging.PurchaseKey> request) {
    long tenant = tenants.caller(subject).tenantId();
    var wanted = Optional.ofNullable(status).map(PurchaseLists::status);
    var after = request.after();
    var query =
        PurchaseOrder.getEntityManager()
            .createQuery(
                ORDERS
                    + (wanted.isPresent() ? " and o.status = :status" : "")
                    + (after.isPresent() ? " and o.number < :number" : "")
                    + " order by o.number desc",
                Object[].class)
            .setParameter("tenant", tenant)
            .setMaxResults(request.limit() + 1);
    wanted.ifPresent(only -> query.setParameter("status", only.wire()));
    after.ifPresent(key -> query.setParameter("number", key.number()));
    return Paging.page(
        query.getResultList(),
        request.limit(),
        page -> page.stream().map(PurchaseLists::row).toList(),
        last -> new Paging.PurchaseKey(((PurchaseOrder) last[0]).number));
  }

  private static PurchaseRules.Status status(String value) {
    return Wire.exact(PurchaseRules.Status.class, value)
        .orElseThrow(
            () -> Refusal.field("status", "Use draft, ordered, closed or cancelled"));
  }

  private static Purchases.OrderRow row(Object[] row) {
    var o = (PurchaseOrder) row[0];
    return new Purchases.OrderRow(
        o.id,
        o.number,
        o.branchId,
        Wire.parse(PurchaseRules.Status.class, o.status),
        supplierName(o, (String) row[1]),
        o.expectedOn,
        o.total,
        o.createdAt);
  }

  /** What a purchase order calls its supplier: as it was when it was ordered, until then as now. */
  private static String supplierName(PurchaseOrder order, String now) {
    return order.supplierName == null ? now : order.supplierName;
  }

  /** One purchase order of the business. */
  @Transactional
  public Purchases.Order one(String subject, long id) {
    return stored(
        PurchaseOrder.inTenant(tenants.caller(subject).tenantId(), id, LockModeType.NONE)
            .orElseThrow(Refusal::notFound));
  }

  /** A purchase order as it is stored, with its lines in the order they were sent. */
  Purchases.Order stored(PurchaseOrder order) {
    return order(
        order,
        Supplier.<Supplier>findById(order.supplierId).name,
        PurchaseOrderLine.list(
            "tenantId = ?1 and poId = ?2 order by id", order.tenantId, order.id));
  }

  /** A purchase order with its lines; the supplier's name of now stands until one is captured. */
  private Purchases.Order order(
      PurchaseOrder o, String supplierName, List<PurchaseOrderLine> lines) {
    var received = receiving.received(o.tenantId, List.of(o.id));
    return new Purchases.Order(
        o.id,
        o.number,
        o.branchId,
        Wire.parse(PurchaseRules.Status.class, o.status),
        o.revision,
        o.supplierId,
        supplierName(o, supplierName),
        o.expectedOn,
        o.note,
        o.total,
        o.createdAt,
        o.orderedAt,
        closed(o),
        ReceivingLists.progress(lines, received),
        lines.stream().map(line -> line(line, ReceivingLists.of(line, received))).toList(),
        receiving.receipts(o));
  }

  private static Purchases.Closed closed(PurchaseOrder order) {
    if (order.closedByUserId == null) return null;
    long owner = Business.<Business>findById(order.tenantId).ownerUserId;
    return new Purchases.Closed(
        order.closedAt,
        AppUser.<AppUser>findById(order.closedByUserId).displayName,
        order.closedByUserId == owner ? Role.OWNER : Role.STAFF);
  }

  private static Purchases.OrderLine line(PurchaseOrderLine l, BigDecimal received) {
    return new Purchases.OrderLine(
        l.id,
        l.variantId,
        l.productName,
        l.variantLabel,
        l.unitId,
        l.unitName,
        l.fractional,
        l.contains,
        l.baseUnitName,
        l.quantity,
        l.cost,
        l.total,
        l.baseQuantity,
        received,
        PurchaseRules.outstanding(l.baseQuantity, received));
  }
}
