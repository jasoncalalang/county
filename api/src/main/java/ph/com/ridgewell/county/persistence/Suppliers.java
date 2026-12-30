package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.util.List;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.AuditChanges;
import ph.com.ridgewell.county.domain.InvitationRules;
import ph.com.ridgewell.county.domain.PhilippineMobile;
import ph.com.ridgewell.county.domain.PurchaseRules;
import ph.com.ridgewell.county.domain.Purchases;
import ph.com.ridgewell.county.domain.Refusal;

/**
 * Who the business buys from (plan PI14). A save takes the business for writing first and locks
 * nothing else, as a save of its units does. What a supplier is called and how it is reached is
 * never logged.
 */
@ApplicationScoped
public class Suppliers {
  /** The id of a supplier that has none yet: no stored one has it. */
  private static final long NEW = 0;

  @Inject AuditLog auditLog;
  @Inject Clock clock;
  @Inject Tenants tenants;

  @Transactional
  public Purchases.Supplier create(String subject, Purchases.SupplierDetails input) {
    var caller = tenants.caller(subject);
    var details = stored(input);
    tenants.locked(caller);
    if (Supplier.count("tenantId", caller.tenantId()) >= PurchaseRules.MAX_SUPPLIERS)
      throw Refusal.conflict(
          "A business has at most " + PurchaseRules.MAX_SUPPLIERS + " suppliers");
    var supplier = new Supplier();
    supplier.tenantId = caller.tenantId();
    checkName(caller.tenantId(), NEW, details.name());
    write(supplier, details);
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

  /**
   * Saves the whole supplier; whether it is active stays as it is when {@code active} is null.
   * Retiring one leaves its purchase orders as they are.
   */
  @Transactional
  public Purchases.Supplier update(
      String subject, long id, Purchases.SupplierDetails input, Boolean active) {
    var caller = tenants.caller(subject);
    var details = stored(input);
    tenants.locked(caller);
    var supplier =
        Supplier.<Supplier>find("tenantId = ?1 and id = ?2", caller.tenantId(), id)
            .firstResultOptional()
            .orElseThrow(Refusal::notFound);
    var before = PurchaseLists.supplier(supplier);
    boolean kept = active == null ? supplier.active : active;
    if (kept) checkName(caller.tenantId(), id, details.name());
    write(supplier, details);
    supplier.active = kept;
    Supplier.flush();
    var saved = PurchaseLists.supplier(supplier);
    auditLog.recordIfChanged(
        caller,
        Times.now(clock),
        Audit.Action.SUPPLIER_UPDATED,
        Audit.Target.supplier(id),
        AuditChanges.supplier(before, saved));
    return saved;
  }

  /**
   * Refuses the name of another active supplier. It is asked before anything is written, since a
   * query writes first what has changed; the business is held, so none is added meanwhile.
   */
  private static void checkName(long tenant, long id, String name) {
    if (Supplier.count(
            "tenantId = ?1 and id <> ?2 and active and lower(name) = lower(?3)",
            tenant,
            id,
            name)
        > 0) throw Refusal.conflict("An active supplier already has this name");
  }

  /** What was typed in the form it is stored in, or refused on its field before anything is read. */
  private static Purchases.SupplierDetails stored(Purchases.SupplierDetails typed) {
    return new Purchases.SupplierDetails(
        typed.name().trim(),
        text(typed.contactName()),
        mobile(typed.mobile()),
        InvitationRules.canonical(typed.email()).orElse(null),
        text(typed.address()),
        text(typed.note()));
  }

  private static void write(Supplier supplier, Purchases.SupplierDetails details) {
    supplier.name = details.name();
    supplier.contactName = details.contactName();
    supplier.mobile = details.mobile();
    supplier.email = details.email();
    supplier.address = details.address();
    supplier.note = details.note();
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
