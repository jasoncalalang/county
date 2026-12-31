package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.time.Instant;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.AuditChanges;
import ph.com.ridgewell.county.domain.BranchResult;
import ph.com.ridgewell.county.domain.BranchRules;
import ph.com.ridgewell.county.domain.Refusal;

/**
 * The owner's changes of what a branch is (ADR 0024, Decision 1). A save takes the business for
 * writing first and locks nothing else: the branches are guarded by it.
 */
@ApplicationScoped
public class BranchEdits {
  @Inject AuditLog auditLog;
  @Inject Branches branches;
  @Inject DeliveryCalendars calendars;
  @Inject Clock clock;
  @Inject Tenants tenants;

  /**
   * Opens a branch that delivers as the first one does today: its cut-off, its days, its weekday
   * cut-offs and its days without delivery to come. It has nothing in stock.
   */
  @Transactional
  public BranchResult create(String subject, String submitted) {
    var caller = tenants.caller(subject);
    String name = Refusal.within("name", () -> BranchRules.name(submitted));
    tenants.locked(caller);
    Instant now = Times.now(clock);
    checkRoom(caller.tenantId());
    checkName(caller.tenantId(), name);
    var first = branches.first(caller.tenantId());
    var branch = new Branch();
    branch.tenantId = caller.tenantId();
    branch.name = name;
    branch.cutoff = first.cutoff;
    branch.deliveryDays = first.deliveryDays.clone();
    branch.createdAt = now;
    branch.persist();
    calendars.copy(first, branch, Quotes.today(now));
    var created = BranchLists.of(branch, first.id);
    auditLog.record(
        caller,
        now,
        Audit.Action.BRANCH_CREATED,
        Audit.Target.branch(branch.id),
        AuditChanges.created(created));
    return created;
  }

  private static void checkRoom(long tenant) {
    if (Branch.count("tenantId = ?1 and active", tenant) >= BranchRules.MAX_OPEN)
      throw Refusal.conflict("A business has at most " + BranchRules.MAX_OPEN + " open branches");
    if (Branch.count("tenantId", tenant) >= BranchRules.MAX_ALL)
      throw Refusal.conflict(
          "A business has at most " + BranchRules.MAX_ALL + " branches, closed ones included");
  }

  private static void checkName(long tenant, String name) {
    if (Branch.count("tenantId = ?1 and active and lower(name) = lower(?2)", tenant, name) > 0)
      throw Refusal.conflict("An open branch already has this name");
  }
}
