package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.AuditChanges;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.UnitRules;

/** The units a business sells by: names of its own, each whole or taking fractions (ADR 0017). */
@ApplicationScoped
public class Units {
  /** Why a retired unit is not picked for a product. */
  static final String RETIRED = "This unit is retired";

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
    unit.fractional = input.fractional();
    var saved = save(unit, input.name());
    auditLog.record(
        caller,
        Times.now(clock),
        Audit.Action.UNIT_CREATED,
        Audit.Target.unit(saved.id()),
        AuditChanges.created(saved));
    return saved;
  }

  /**
   * Renames, retires or restores a unit. Products keep working under a retired one, and what was
   * already written with it keeps the name it had. Whether it takes fractions never changes.
   */
  @Transactional
  public Results.Unit update(String subject, long id, Requests.UnitEdit input) {
    var caller = tenants.caller(subject);
    tenants.locked(caller);
    var unit = inTenant(caller.tenantId(), id).orElseThrow(Refusal::notFound);
    var before = view(unit);
    if (input.active() != null) unit.active = input.active();
    var saved = save(unit, input.name());
    auditLog.recordIfChanged(
        caller,
        Times.now(clock),
        Audit.Action.UNIT_UPDATED,
        Audit.Target.unit(id),
        AuditChanges.unit(before, saved));
    return saved;
  }

  private static Results.Unit save(Unit unit, String name) {
    unit.name = name.trim();
    unit.persist();
    Unit.flush();
    return view(unit);
  }

  /** The unit of the business that is meant, retired or not; empty when it has no such unit. */
  Optional<Unit> find(long tenantId, Requests.UnitChoice choice) {
    return switch (choice) {
      case Requests.UnitChoice.ById byId -> inTenant(tenantId, byId.id());
      case Requests.UnitChoice.ByCode byCode ->
          Unit.find("tenantId = ?1 and code = ?2", tenantId, byCode.code()).firstResultOptional();
    };
  }

  /** The code the release before units knows a unit of the business by. */
  String legacyCode(long tenantId, long id) {
    var unit = inTenant(tenantId, id).orElseThrow();
    return UnitRules.legacyCode(unit.code, unit.fractional);
  }

  private static Optional<Unit> inTenant(long tenantId, long id) {
    return Unit.find("tenantId = ?1 and id = ?2", tenantId, id).firstResultOptional();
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
