package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.NONE;
import static jakarta.persistence.LockModeType.PESSIMISTIC_READ;
import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import io.quarkus.panache.common.Sort;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.AuditChanges;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.Money;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Results;

/** The owner's price tiers, the tier prices of products, and which tier a reseller is on. */
@ApplicationScoped
public class PriceTiers {
  @Inject AuditLog auditLog;
  @Inject Clock clock;
  @Inject Resellers resellers;
  @Inject SellingUnits sellingUnits;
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

  /** The tier with every product's prices on it, active products first. */
  @Transactional
  public Results.TierPrices tierPrices(String subject, long tierId) {
    long tenant = tenants.of(subject).id;
    return prices(tier(tenant, tierId));
  }

  private Results.TierPrices prices(PriceTier tier) {
    var prices = SellingUnitTierPrice.onTier(tier.tenantId, tier.id);
    var sold = sellingUnits.ofAll(tier.tenantId);
    var products =
        Product.<Product>list(
                "tenantId", Sort.descending("active").and("id"), tier.tenantId)
            .stream()
            .map(p -> prices(p, sold.get(p.id), prices))
            .toList();
    return new Results.TierPrices(tier.id, tier.name, tier.active, products);
  }

  /** One product's row: its base unit's prices, with those of its bigger units inside. */
  private static Results.TierProductPrice prices(
      Product product, List<Results.SellingUnit> sold, Map<Long, BigDecimal> prices) {
    var base = sold.getFirst();
    return new Results.TierProductPrice(
        product.id,
        product.name,
        base.id(),
        base.unit(),
        base.price(),
        prices.get(base.id()),
        sold.stream()
            .skip(1)
            .map(
                s ->
                    new Results.TierSellingUnitPrice(
                        s.id(), s.unit(), s.contains(), s.price(), prices.get(s.id())))
            .toList());
  }

  private static PriceTier tier(long tenant, long id) {
    return PriceTier.inTenant(tenant, id, NONE).orElseThrow(Refusal::notFound);
  }

  /** Exclusive lock: a placement reading a tier price of the product waits for the edit to commit. */
  private static Product lockedProduct(Caller caller, long id) {
    return Product.inTenant(caller.tenantId(), id, PESSIMISTIC_WRITE)
        .orElseThrow(Refusal::notFound);
  }

  /** Sets the price of the product's base unit on the tier. */
  @Transactional
  public Results.TierPrices setTierPrice(
      String subject, long productId, long tierId, BigDecimal price) {
    var caller = tenants.caller(subject);
    var product = lockedProduct(caller, productId);
    return set(caller, product, sellingUnits.base(product), tierId, price);
  }

  /** Sets the price of one of the product's selling units on the tier. */
  @Transactional
  public Results.TierPrices setSellingUnitTierPrice(
      String subject, long productId, long sellingUnitId, long tierId, BigDecimal price) {
    var caller = tenants.caller(subject);
    var product = lockedProduct(caller, productId);
    return set(caller, product, sellingUnits.of(product, sellingUnitId), tierId, price);
  }

  /** Takes the price of the product's base unit off the tier. */
  @Transactional
  public void clearTierPrice(String subject, long productId, long tierId) {
    var caller = tenants.caller(subject);
    var product = lockedProduct(caller, productId);
    clear(caller, product, sellingUnits.base(product), tierId);
  }

  /** Takes the price of one of the product's selling units off the tier. */
  @Transactional
  public void clearSellingUnitTierPrice(
      String subject, long productId, long sellingUnitId, long tierId) {
    var caller = tenants.caller(subject);
    var product = lockedProduct(caller, productId);
    clear(caller, product, sellingUnits.of(product, sellingUnitId), tierId);
  }

  private Results.TierPrices set(
      Caller caller, Product product, Results.SellingUnit sellingUnit, long tierId, BigDecimal submitted) {
    long tenant = caller.tenantId();
    var tier = tier(tenant, tierId);
    BigDecimal price = Money.price(submitted);
    var existing = SellingUnitTierPrice.of(tenant, sellingUnit.id(), tierId);
    BigDecimal before = existing.map(p -> p.price).orElse(null);
    var row = existing.orElseGet(SellingUnitTierPrice::new);
    row.tenantId = tenant;
    row.sellingUnitId = sellingUnit.id();
    row.priceTierId = tierId;
    row.price = price;
    row.persist();
    SellingUnitTierPrice.flush();
    if (isBase(product, sellingUnit)) ProductTierPrice.write(tenant, product.id, tierId, price);
    auditLog.recordIfChanged(
        caller,
        Times.now(clock),
        Audit.Action.TIER_PRICE_SET,
        Audit.Target.tierPrice(product.id, sellingUnit.id(), tierId),
        AuditChanges.tierPrice(before, price));
    return prices(tier);
  }

  private void clear(
      Caller caller, Product product, Results.SellingUnit sellingUnit, long tierId) {
    long tenant = caller.tenantId();
    tier(tenant, tierId);
    var existing = SellingUnitTierPrice.of(tenant, sellingUnit.id(), tierId);
    BigDecimal cleared = existing.map(p -> p.price).orElse(null);
    existing.ifPresent(SellingUnitTierPrice::delete);
    SellingUnitTierPrice.flush();
    if (isBase(product, sellingUnit)) ProductTierPrice.remove(tenant, product.id, tierId);
    auditLog.recordIfChanged(
        caller,
        Times.now(clock),
        Audit.Action.TIER_PRICE_CLEARED,
        Audit.Target.tierPrice(product.id, sellingUnit.id(), tierId),
        AuditChanges.tierPrice(cleared, null));
  }

  /** Whether this is the unit whose tier prices the release before selling units reads. */
  private boolean isBase(Product product, Results.SellingUnit sellingUnit) {
    return sellingUnits.base(product).id() == sellingUnit.id();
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
