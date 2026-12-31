package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;
import java.time.Instant;
import java.util.List;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.Caller;

/**
 * The audit log's one writer (plan PI6). A service calls it after its last check and flush, in its
 * own transaction ({@code MANDATORY}: with none it refuses), with the caller it resolved from the
 * verified subject and the time it read after its last lock. It reads no clock, takes no lock and
 * never updates or deletes: entries are inserted and never locked (ADR 0015).
 */
@ApplicationScoped
public class AuditLog {
  /** Writes one entry and its changes. */
  @Transactional(Transactional.TxType.MANDATORY)
  public void record(
      Caller caller, Instant at, Audit.Action action, Audit.Target target, List<Audit.Change> changes) {
    write(target.branchId(), caller, at, action, target, changes);
  }

  /**
   * Writes one entry of what was done at a branch to something that is not a branch: the entry names
   * both.
   */
  @Transactional(Transactional.TxType.MANDATORY)
  public void recordAt(
      long branchId,
      Caller caller,
      Instant at,
      Audit.Action action,
      Audit.Target target,
      List<Audit.Change> changes) {
    write(branchId, caller, at, action, target, changes);
  }

  private static void write(
      Long branchId,
      Caller caller,
      Instant at,
      Audit.Action action,
      Audit.Target target,
      List<Audit.Change> changes) {
    action.check(target);
    var entry = new AuditEntry();
    entry.tenantId = caller.tenantId();
    entry.at = at;
    entry.actorUserId = caller.userId();
    entry.action = action.wire();
    entry.productId = target.productId();
    entry.priceTierId = target.priceTierId();
    entry.resellerId = target.resellerId();
    entry.quoteId = target.quoteId();
    entry.staffUserId = target.staffUserId();
    entry.invitationId = target.invitationId();
    entry.unitId = target.unitId();
    entry.sellingUnitId = target.sellingUnitId();
    entry.variantId = target.variantId();
    entry.supplierId = target.supplierId();
    entry.purchaseOrderId = target.purchaseOrderId();
    entry.branchId = branchId;
    entry.persist();
    for (Audit.Change change : changes) {
      var row = new AuditChange();
      row.tenantId = caller.tenantId();
      row.entryId = entry.id;
      row.field = change.field().wire();
      row.fromValue = change.from();
      row.toValue = change.to();
      row.persist();
    }
    AuditEntry.flush();
  }

  /** Writes the entry only when the save changed a recorded value: a save of the same values is none. */
  @Transactional(Transactional.TxType.MANDATORY)
  public void recordIfChanged(
      Caller caller, Instant at, Audit.Action action, Audit.Target target, List<Audit.Change> changes) {
    if (!changes.isEmpty()) record(caller, at, action, target, changes);
  }

  /** {@link #recordAt}, only when the save changed a recorded value. */
  @Transactional(Transactional.TxType.MANDATORY)
  public void recordAtIfChanged(
      long branchId,
      Caller caller,
      Instant at,
      Audit.Action action,
      Audit.Target target,
      List<Audit.Change> changes) {
    if (!changes.isEmpty()) recordAt(branchId, caller, at, action, target, changes);
  }
}
