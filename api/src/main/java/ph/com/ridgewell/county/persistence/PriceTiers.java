package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_READ;
import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import io.quarkus.panache.common.Sort;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.time.Clock;
import java.util.List;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.AuditChanges;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Results;

/** The owner's price tiers, and which tier a reseller is on. */
@ApplicationScoped
public class PriceTiers {
  @Inject AuditLog auditLog;
  @Inject Clock clock;
  @Inject Resellers resellers;
  @Inject Tenants tenants;

  @Transactional
  public List<Results.PriceTier> priceTiers(String subject) {
    return PriceTier.<PriceTier>list(
            "tenantId", Sort.descending("active").and("id"), tenants.of(subject).id)
        .stream()
        .map(PriceTiers::view)
        .toList();
  }

  @Transactional
  public Results.PriceTier createPriceTier(String subject, String name, Boolean active) {
    var caller = tenants.caller(subject);
    var tier = new PriceTier();
    tier.tenantId = caller.tenantId();
    tier.active = active == null || active;
    var saved = save(tier, name);
    auditLog.record(
        caller,
        Times.now(clock),
        Audit.Action.PRICE_TIER_CREATED,
        Audit.Target.priceTier(saved.id()),
        AuditChanges.created(saved));
    return saved;
  }

  @Transactional
  public Results.PriceTier updatePriceTier(
      String subject, long id, String name, Boolean active) {
    var caller = tenants.caller(subject);
    var tier =
        PriceTier.inTenant(caller.tenantId(), id, PESSIMISTIC_WRITE)
            .orElseThrow(Refusal::notFound);
    var before = view(tier);
    if (active != null) tier.active = active;
    var saved = save(tier, name);
    auditLog.recordIfChanged(
        caller,
        Times.now(clock),
        Audit.Action.PRICE_TIER_UPDATED,
        Audit.Target.priceTier(id),
        AuditChanges.priceTier(before, saved));
    return saved;
  }

  private static Results.PriceTier save(PriceTier tier, String name) {
    tier.name = name.trim();
    tier.persist();
    PriceTier.flush();
    return view(tier);
  }

  private static Results.PriceTier view(PriceTier t) {
    return new Results.PriceTier(t.id, t.name, t.active);
  }

  /** Puts the reseller on an active tier of the business. */
  @Transactional
  public Results.Reseller assignResellerTier(String subject, long id, long tierId) {
    var caller = tenants.caller(subject);
    long tenant = caller.tenantId();
    var reseller = lockedReseller(tenant, id);
    // Read-locked after the reseller (reseller -> tier), so a concurrent deactivation, which
    // holds the tier's write lock, finishes first and the active check sees its result.
    var tier = PriceTier.inTenant(tenant, tierId, PESSIMISTIC_READ).orElseThrow(Refusal::notFound);
    if (!tier.active) throw Refusal.field("priceTierId", "Price tier is not active");
    Long beforeId = reseller.priceTierId;
    String before = tierName(reseller);
    reseller.priceTierId = tier.id;
    Reseller.flush();
    recordResellerTier(caller, id, AuditChanges.resellerTier(beforeId, before, tier.id, tier.name));
    return resellers.view(reseller, null);
  }

  /** Takes the reseller off any tier, back to the products' base prices. */
  @Transactional
  public Results.Reseller clearResellerTier(String subject, long id) {
    var caller = tenants.caller(subject);
    var reseller = lockedReseller(caller.tenantId(), id);
    Long beforeId = reseller.priceTierId;
    String before = tierName(reseller);
    reseller.priceTierId = null;
    Reseller.flush();
    recordResellerTier(caller, id, AuditChanges.resellerTier(beforeId, before, null, null));
    return resellers.view(reseller, null);
  }

  /** The name of the tier the reseller is on, read without a lock, or null for base prices. */
  private static String tierName(Reseller reseller) {
    if (reseller.priceTierId == null) return null;
    return PriceTier.getEntityManager()
        .createQuery("select t.name from PriceTier t where t.tenantId = ?1 and t.id = ?2", String.class)
        .setParameter(1, reseller.tenantId)
        .setParameter(2, reseller.priceTierId)
        .getSingleResult();
  }

  private void recordResellerTier(Caller caller, long reseller, List<Audit.Change> changes) {
    auditLog.recordIfChanged(
        caller,
        Times.now(clock),
        Audit.Action.RESELLER_TIER_CHANGED,
        Audit.Target.reseller(reseller),
        changes);
  }

  private static Reseller lockedReseller(long tenant, long id) {
    return Reseller.inTenant(tenant, id, PESSIMISTIC_WRITE).orElseThrow(Refusal::notFound);
  }
}
