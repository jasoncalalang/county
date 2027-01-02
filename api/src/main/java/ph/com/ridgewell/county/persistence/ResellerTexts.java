package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.util.List;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Results;

/**
 * Whether a reseller is texted (ADR 0028, 17): an owner starts it, and any member stops it. One
 * already so changes and records nothing. It can be started before Semaphore is connected.
 */
@ApplicationScoped
public class ResellerTexts {
  @Inject AuditLog auditLog;
  @Inject Clock clock;
  @Inject Resellers resellers;
  @Inject Tenants tenants;

  @Transactional
  public Results.Reseller start(String subject, long id) {
    return set(subject, id, true, Audit.Action.RESELLER_SMS_STARTED);
  }

  @Transactional
  public Results.Reseller stop(String subject, long id) {
    return set(subject, id, false, Audit.Action.RESELLER_SMS_STOPPED);
  }

  private Results.Reseller set(String subject, long id, boolean sms, Audit.Action action) {
    var caller = tenants.caller(subject);
    var reseller =
        Reseller.inTenant(caller.tenantId(), id, PESSIMISTIC_WRITE)
            .orElseThrow(Refusal::notFound);
    if (reseller.sms != sms) {
      reseller.sms = sms;
      auditLog.record(caller, Times.now(clock), action, Audit.Target.reseller(id), List.of());
    }
    return resellers.view(reseller);
  }
}
