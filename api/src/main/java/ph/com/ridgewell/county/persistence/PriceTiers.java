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
import ph.com.ridgewell.county.api.*;

/** The owner's price tiers, the tier prices of products, and which tier a reseller is on. */
@ApplicationScoped
public class PriceTiers {
  @Inject Resellers resellers;

  @Transactional
  public List<Views.PriceTier> priceTiers(String subject) {
    return PriceTier.<PriceTier>list(
            "tenantId", Sort.descending("active").and("id"), Owners.tenant(subject).id)
        .stream()
        .map(PriceTiers::view)
        .toList();
  }

  @Transactional
  public Views.PriceTier createPriceTier(String subject, Inputs.PriceTier input) {
    var tier = new PriceTier();
    tier.tenantId = Owners.tenant(subject).id;
    tier.active = input.active() == null || input.active();
    return save(tier, input);
  }

  @Transactional
  public Views.PriceTier updatePriceTier(String subject, long id, Inputs.PriceTier input) {
    var tier =
        PriceTier.inTenant(Owners.tenant(subject).id, id, PESSIMISTIC_WRITE)
            .orElseThrow(() -> new Problem(404, "Not found"));
    if (input.active() != null) tier.active = input.active();
    return save(tier, input);
  }

  private static Views.PriceTier save(PriceTier tier, Inputs.PriceTier input) {
    tier.name = input.name().trim();
    tier.persist();
    PriceTier.flush();
    return view(tier);
  }

  private static Views.PriceTier view(PriceTier t) {
    return new Views.PriceTier(t.id, t.name, t.active);
  }

  @Transactional
  public Views.TierPrices tierPrices(String subject, long tierId) {
    long tenant = Owners.tenant(subject).id;
    var tier =
        PriceTier.inTenant(tenant, tierId, NONE).orElseThrow(() -> new Problem(404, "Not found"));
    Map<Long, BigDecimal> overrides = new HashMap<>();
    for (ProductTierPrice p :
        ProductTierPrice.<ProductTierPrice>list(
            "tenantId = ?1 and priceTierId = ?2", tenant, tierId)) overrides.put(p.productId, p.price);
    var products =
        Product.<Product>list("tenantId", Sort.descending("active").and("id"), tenant).stream()
            .map(
                p ->
                    new Views.TierProductPrice(
                        p.id, p.name, p.unit, p.price, overrides.get(p.id)))
            .toList();
    return new Views.TierPrices(tier.id, tier.name, tier.active, products);
  }

  @Transactional
  public Views.TierPrices setTierPrice(
      String subject, long productId, long tierId, Inputs.TierPrice input) {
    long tenant = Owners.tenant(subject).id;
    // Exclusive product lock: a placement reading this tier price waits for the edit to commit.
    Product.inTenant(tenant, productId, PESSIMISTIC_WRITE)
        .orElseThrow(() -> new Problem(404, "Not found"));
    var tier =
        PriceTier.inTenant(tenant, tierId, NONE).orElseThrow(() -> new Problem(404, "Not found"));
    BigDecimal price = input.price().setScale(2, RoundingMode.UNNECESSARY);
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
    long tenant = Owners.tenant(subject).id;
    Product.inTenant(tenant, productId, PESSIMISTIC_WRITE)
        .orElseThrow(() -> new Problem(404, "Not found"));
    PriceTier.inTenant(tenant, tierId, NONE).orElseThrow(() -> new Problem(404, "Not found"));
    ProductTierPrice.delete(
        "tenantId = ?1 and productId = ?2 and priceTierId = ?3", tenant, productId, tierId);
  }

  @Transactional
  public Views.Reseller assignResellerTier(String subject, long id, Inputs.ResellerTier input) {
    long tenant = Owners.tenant(subject).id;
    var reseller =
        Reseller.inTenant(tenant, id, PESSIMISTIC_WRITE)
            .orElseThrow(() -> new Problem(404, "Not found"));
    if (input.priceTierId() == null) {
      reseller.priceTierId = null;
    } else {
      // Read-locked after the reseller (reseller -> tier), so a concurrent deactivation, which
      // holds the tier's write lock, finishes first and the active check sees its result.
      var tier =
          PriceTier.inTenant(tenant, input.priceTierId(), PESSIMISTIC_READ)
              .orElseThrow(() -> new Problem(404, "Not found"));
      if (!tier.active) throw Problem.field("priceTierId", "Price tier is not active");
      reseller.priceTierId = tier.id;
    }
    Reseller.flush();
    return resellers.view(reseller, null);
  }
}
