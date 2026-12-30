package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.util.List;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.InvitationRules;
import ph.com.ridgewell.county.domain.PhilippineMobile;
import ph.com.ridgewell.county.domain.Purchases;
import ph.com.ridgewell.county.domain.Refusal;

/**
 * Who the business buys from (plan PI14). A save takes the business for writing first and locks
 * nothing else, as a save of its units does. What a supplier is called and how it is reached is
 * never logged.
 */
@ApplicationScoped
public class Suppliers {
  @Inject AuditLog auditLog;
  @Inject Clock clock;
  @Inject Tenants tenants;

  @Transactional
  public Purchases.Supplier create(String subject, Purchases.SupplierDetails input) {
    var caller = tenants.caller(subject);
    tenants.locked(caller);
    var supplier = new Supplier();
    supplier.tenantId = caller.tenantId();
    write(supplier, input);
    supplier.persist();
    Supplier.flush();
    auditLog.record(
        caller,
        Times.now(clock),
        Audit.Action.SUPPLIER_CREATED,
        Audit.Target.supplier(supplier.id),
        List.of());
    return PurchaseLists.supplier(supplier);
  }

  private static void write(Supplier supplier, Purchases.SupplierDetails input) {
    supplier.name = input.name().trim();
    supplier.contactName = text(input.contactName());
    supplier.mobile = mobile(input.mobile());
    supplier.email = InvitationRules.canonical(input.email()).orElse(null);
    supplier.address = text(input.address());
    supplier.note = text(input.note());
  }

  private static String text(String typed) {
    return typed == null ? "" : typed.trim();
  }

  private static String mobile(String typed) {
    if (typed == null) return null;
    try {
      return PhilippineMobile.normalize(typed);
    } catch (IllegalArgumentException e) {
      throw Refusal.field("mobile", e.getMessage());
    }
  }
}
