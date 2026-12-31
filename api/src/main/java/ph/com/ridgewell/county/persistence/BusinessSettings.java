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
 * The owner's save of the business's name and of its first branch's cut-off and delivery days,
 * which the business's own columns repeat for the release before. It locks the business row as
 * it first reads it (the only row it locks, ADR 0013), so it waits for a placement or quote that
 * holds the row and cannot write back the numbers it read before the wait.
 */
@ApplicationScoped
public class BusinessSettings {
  @Inject AuditLog auditLog;
  @Inject Branches branches;
  @Inject Clock clock;
  @Inject Tenants tenants;

  /** Saves the settings and records settings_changed with the fields that differ, if any. */
  @Transactional
  public Results.Business save(String subject, Requests.Settings input) {
    var caller = tenants.caller(subject);
    var business = tenants.locked(caller);
    var first = branches.first(caller.tenantId());
    var before = BusinessResults.of(business, first);
    business.applySettings(input);
    first.applySettings(input);
    Business.flush();
    var after = BusinessResults.of(business, first);
    auditLog.recordIfChanged(
        caller,
        Times.now(clock),
        Audit.Action.SETTINGS_CHANGED,
        Audit.Target.business(),
        AuditChanges.settings(before, after));
    return after;
  }
}
