package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import java.util.List;
import ph.com.ridgewell.county.domain.PurchaseRules;
import ph.com.ridgewell.county.domain.Purchases;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Wire;

/** What is read of the suppliers and of what is ordered of them (plan PI14). It locks nothing. */
@ApplicationScoped
public class PurchaseLists {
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

  /** One purchase order of the business. */
  @Transactional
  public Purchases.Order one(String subject, long id) {
    return stored(
        PurchaseOrder.inTenant(tenants.caller(subject).tenantId(), id, LockModeType.NONE)
            .orElseThrow(Refusal::notFound));
  }

  /** A purchase order as it is stored, with its lines in the order they were sent. */
  static Purchases.Order stored(PurchaseOrder order) {
    return order(
        order,
        Supplier.<Supplier>findById(order.supplierId).name,
        PurchaseOrderLine.list(
            "tenantId = ?1 and poId = ?2 order by id", order.tenantId, order.id));
  }

  /** A purchase order with its lines; the supplier's name of now stands until one is captured. */
  static Purchases.Order order(PurchaseOrder o, String supplierName, List<PurchaseOrderLine> lines) {
    return new Purchases.Order(
        o.id,
        o.number,
        Wire.parse(PurchaseRules.Status.class, o.status),
        o.revision,
        o.supplierId,
        o.supplierName == null ? supplierName : o.supplierName,
        o.expectedOn,
        o.note,
        o.total,
        o.createdAt,
        o.orderedAt,
        o.closedAt,
        lines.stream().map(PurchaseLists::line).toList());
  }

  private static Purchases.OrderLine line(PurchaseOrderLine l) {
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
        l.baseQuantity);
  }
}
