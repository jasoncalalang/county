package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.AuditChanges;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;

/**
 * The owner's save of the business's name and of the cut-off and delivery days of a branch, the
 * first where none is named; the business's own columns repeat the first one's for the release
 * before. It locks the business row as
 * it first reads it (the only row it locks, ADR 0013), so it waits for a placement or quote that
 * holds the row and cannot write back the numbers it read before the wait.
 */
@ApplicationScoped
public class BusinessSettings {
  @Inject AuditLog auditLog;
  @Inject Branches branches;
  @Inject Clock clock;
  @Inject Tenants tenants;

  /**
   * Saves the settings and records settings_changed with the fields that differ, if any. The entry
   * names the branch only when it is not the first, which is meant where none is named.
   */
  @Transactional
  public Results.Business save(
      String subject, Requests.NamedBranch of, Requests.Settings input) {
    var caller = tenants.caller(subject);
    var business = tenants.locked(caller);
    var branch = branches.toChange(caller.tenantId(), of);
    var before = BusinessResults.of(business, branch);
    business.name = input.name().trim();
    branch.applySettings(input);
    var first = branches.first(caller.tenantId());
    business.follow(first);
    Business.flush();
    var after = BusinessResults.of(business, branch);
    var action = Audit.Action.SETTINGS_CHANGED;
    var target = Audit.Target.business();
    var changes = AuditChanges.settings(before, after);
    var now = Times.now(clock);
    if (branch.id.equals(first.id)) auditLog.recordIfChanged(caller, now, action, target, changes);
    else auditLog.recordAtIfChanged(branch.id, caller, now, action, target, changes);
    return after;
  }
}
