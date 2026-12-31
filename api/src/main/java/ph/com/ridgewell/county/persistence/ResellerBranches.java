package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_READ;
import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.AuditChanges;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Results;

/**
 * Moves a reseller to another branch (ADR 0024, Decision 4). Lock order: the reseller, for writing,
 * then the business, shared, which a close of the branch waits for and which waits for one.
 */
@ApplicationScoped
public class ResellerBranches {
  @Inject AuditLog auditLog;
  @Inject Branches branches;
  @Inject Clock clock;
  @Inject Resellers resellers;
  @Inject Tenants tenants;

  /**
   * From now on the reseller's orders are at this branch and dated by it; those placed before stay
   * where they are, and so does what they hold. A move to where the reseller is records nothing.
   */
  @Transactional
  public Results.Reseller move(String subject, long id, long branchId) {
    var caller = tenants.caller(subject);
    long tenant = caller.tenantId();
    var reseller =
        Reseller.inTenant(tenant, id, PESSIMISTIC_WRITE).orElseThrow(Refusal::notFound);
    Business.findById(tenant, PESSIMISTIC_READ);
    var to = branches.toJoin(tenant, branchId);
    var from = branches.of(reseller);
    reseller.branchId = to.id;
    if (!from.id.equals(to.id))
      auditLog.recordAt(
          to.id,
          caller,
          Times.now(clock),
          Audit.Action.RESELLER_BRANCH_CHANGED,
          Audit.Target.reseller(id),
          AuditChanges.resellerBranch(from.name, to.name));
    return resellers.view(reseller, null);
  }
}
