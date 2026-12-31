package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.util.List;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.BranchResult;
import ph.com.ridgewell.county.domain.BranchRules;
import ph.com.ridgewell.county.domain.PurchaseRules;
import ph.com.ridgewell.county.domain.Refusal;

/**
 * Closes a branch once nothing is at it (ADR 0024, Decision 5). It takes the business for writing,
 * which what places or buys there holds too, and then every level of the branch, which what moves
 * its stock holds; what is at the branch is read after both.
 */
@ApplicationScoped
public class BranchClosing {
  @Inject AuditLog auditLog;
  @Inject Branches branches;
  @Inject Clock clock;
  @Inject StockLevels levels;
  @Inject Tenants tenants;

  @Transactional
  public BranchResult close(String subject, long id) {
    var caller = tenants.caller(subject);
    long tenant = caller.tenantId();
    tenants.locked(caller);
    var branch = branches.toChange(tenant, id);
    long first = branches.first(tenant).id;
    levels.heldAt(tenant, id);
    BranchRules.closeBlock(
            id == first,
            Reseller.count("tenantId = ?1 and branchId = ?2", tenant, id),
            SalesOrder.count(
                "tenantId = ?1 and branchId = ?2 and status in ?3", tenant, id, SalesOrder.OPEN),
            PurchaseOrder.count(
                "tenantId = ?1 and branchId = ?2 and status in ?3",
                tenant,
                id,
                List.of(PurchaseRules.Status.DRAFT.wire(), PurchaseRules.Status.ORDERED.wire())),
            levels.withStock(tenant, id))
        .ifPresent(
            block -> {
              throw Refusal.conflict(block.sentence());
            });
    branch.active = false;
    auditLog.record(
        caller,
        Times.now(clock),
        Audit.Action.BRANCH_CLOSED,
        Audit.Target.branch(id),
        List.of());
    return BranchLists.of(branch, first);
  }
}
