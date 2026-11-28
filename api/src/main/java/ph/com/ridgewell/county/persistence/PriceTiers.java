package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.NONE;
import static jakarta.persistence.LockModeType.PESSIMISTIC_READ;
import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import io.quarkus.panache.common.Sort;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Results;

/** The owner's price tiers, the tier prices of products, and which tier a reseller is on. */
@ApplicationScoped
public class PriceTiers {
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
    var tier = new PriceTier();
    tier.tenantId = tenants.of(subject).id;
    tier.active = active == null || active;
    return save(tier, name);
  }

  @Transactional
  public Results.PriceTier updatePriceTier(
      String subject, long id, String name, Boolean active) {
    var tier =
        PriceTier.inTenant(tenants.of(subject).id, id, PESSIMISTIC_WRITE)
            .orElseThrow(() -> Refusal.notFound());
    if (active != null) tier.active = active;
    return save(tier, name);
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

  @Transactional
  public Results.TierPrices tierPrices(String subject, long tierId) {
    long tenant = tenants.of(subject).id;
    var tier =
        PriceTier.inTenant(tenant, tierId, NONE).orElseThrow(() -> Refusal.notFound());
    Map<Long, BigDecimal> overrides = new HashMap<>();
    for (ProductTierPrice p :
        ProductTierPrice.<ProductTierPrice>list(
            "tenantId = ?1 and priceTierId = ?2", tenant, tierId)) overrides.put(p.productId, p.price);
    var products =
        Product.<Product>list("tenantId", Sort.descending("active").and("id"), tenant).stream()
            .map(
                p ->
                    new Results.TierProductPrice(
                        p.id, p.name, p.unit, p.price, overrides.get(p.id)))
            .toList();
    return new Results.TierPrices(tier.id, tier.name, tier.active, products);
  }

  @Transactional
  public Results.TierPrices setTierPrice(
      String subject, long productId, long tierId, BigDecimal unitPrice) {
    long tenant = tenants.of(subject).id;
    // Exclusive product lock: a placement reading this tier price waits for the edit to commit.
    Product.inTenant(tenant, productId, PESSIMISTIC_WRITE)
        .orElseThrow(() -> Refusal.notFound());
    var tier =
        PriceTier.inTenant(tenant, tierId, NONE).orElseThrow(() -> Refusal.notFound());
    BigDecimal price = unitPrice.setScale(2, RoundingMode.UNNECESSARY);
    var row = ProductTierPrice.of(tenant, productId, tierId).orElseGet(ProductTierPrice::new);
    row.tenantId = tenant;
    row.productId = productId;
    row.priceTierId = tierId;
    row.price = price;
    row.persist();
    ProductTierPrice.flush();
    return tierPrices(subject, tier.id);
  }

  @Transactional
  public void clearTierPrice(String subject, long productId, long tierId) {
    long tenant = tenants.of(subject).id;
    Product.inTenant(tenant, productId, PESSIMISTIC_WRITE)
        .orElseThrow(() -> Refusal.notFound());
    PriceTier.inTenant(tenant, tierId, NONE).orElseThrow(() -> Refusal.notFound());
    ProductTierPrice.delete(
        "tenantId = ?1 and productId = ?2 and priceTierId = ?3", tenant, productId, tierId);
  }

  /** Puts the reseller on an active tier of the business. */
  @Transactional
  public Results.Reseller assignResellerTier(String subject, long id, long tierId) {
    long tenant = tenants.of(subject).id;
    var reseller = lockedReseller(tenant, id);
    // Read-locked after the reseller (reseller -> tier), so a concurrent deactivation, which
    // holds the tier's write lock, finishes first and the active check sees its result.
    var tier = PriceTier.inTenant(tenant, tierId, PESSIMISTIC_READ).orElseThrow(Refusal::notFound);
    if (!tier.active) throw Refusal.field("priceTierId", "Price tier is not active");
    reseller.priceTierId = tier.id;
    Reseller.flush();
    return resellers.view(reseller, null);
  }

  /** Takes the reseller off any tier, back to the products' base prices. */
  @Transactional
  public Results.Reseller clearResellerTier(String subject, long id) {
    var reseller = lockedReseller(tenants.of(subject).id, id);
    reseller.priceTierId = null;
    Reseller.flush();
    return resellers.view(reseller, null);
  }

  private static Reseller lockedReseller(long tenant, long id) {
    return Reseller.inTenant(tenant, id, PESSIMISTIC_WRITE).orElseThrow(Refusal::notFound);
  }
}
