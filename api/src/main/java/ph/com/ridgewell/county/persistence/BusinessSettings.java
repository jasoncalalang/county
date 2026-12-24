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
 * The owner's save of the business's name, cut-off and delivery days. It locks the business row as
 * it first reads it (the only row it locks, ADR 0013), so it waits for a placement or quote that
 * holds the row and cannot write back the numbers it read before the wait.
 */
@ApplicationScoped
public class BusinessSettings {
  @Inject AuditLog auditLog;
  @Inject Clock clock;
  @Inject Tenants tenants;

  /** Saves the settings and records settings_changed with the fields that differ, if any. */
  @Transactional
  public Results.Business save(String subject, Requests.Settings input) {
    var caller = tenants.caller(subject);
    var business = tenants.locked(caller);
    var before = BusinessResults.of(business);
    business.applySettings(input);
    Business.flush();
    var after = BusinessResults.of(business);
    auditLog.recordIfChanged(
        caller,
        Times.now(clock),
        Audit.Action.SETTINGS_CHANGED,
        Audit.Target.business(),
        AuditChanges.settings(before, after));
    return after;
  }
}
