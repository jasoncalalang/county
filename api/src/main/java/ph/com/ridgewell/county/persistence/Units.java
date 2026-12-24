package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.util.List;
import ph.com.ridgewell.county.domain.Results;

/** The units a business sells by: names of its own, each whole or taking fractions (ADR 0017). */
@ApplicationScoped
public class Units {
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
