package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.util.List;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.AuditChanges;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.UnitRules;

/** The units a business sells by: names of its own, each whole or taking fractions (ADR 0017). */
@ApplicationScoped
public class Units {
  @Inject AuditLog auditLog;
  @Inject Clock clock;
  @Inject Tenants tenants;

  /** The business's units, active first, then by name. */
  @Transactional
  public List<Results.Unit> list(String subject) {
    return Unit.<Unit>list(
            "tenantId = ?1 order by active desc, lower(name), id",
            tenants.caller(subject).tenantId())
        .stream()
        .map(Units::view)
        .toList();
  }

  /**
   * Adds a unit. Its business is locked for writing first (the only row a change of units locks,
   * ADR 0013), so that two at once cannot both take the last place.
   */
  @Transactional
  public Results.Unit create(String subject, Requests.Unit input) {
    var caller = tenants.caller(subject);
    tenants.locked(caller);
    if (Unit.count("tenantId", caller.tenantId()) >= UnitRules.MAX_UNITS)
      throw Refusal.conflict("A business has at most " + UnitRules.MAX_UNITS + " units");
    var unit = new Unit();
    unit.tenantId = caller.tenantId();
    unit.name = input.name().trim();
    unit.fractional = input.fractional();
    unit.persist();
    Unit.flush();
    var saved = view(unit);
    auditLog.record(
        caller,
        Times.now(clock),
        Audit.Action.UNIT_CREATED,
        Audit.Target.unit(saved.id()),
        AuditChanges.created(saved));
    return saved;
  }

  /** Gives a new business the three units each one starts with. */
  void seed(long tenantId) {
    seed(tenantId, "pack", false);
    seed(tenantId, "kg", true);
    seed(tenantId, "pc", false);
  }

  private static void seed(long tenantId, String code, boolean fractional) {
    var unit = new Unit();
    unit.tenantId = tenantId;
    unit.name = code;
    unit.fractional = fractional;
    unit.code = code;
    unit.persist();
  }

  private static Results.Unit view(Unit u) {
    return new Results.Unit(u.id, u.name, u.fractional, u.active);
  }
}
