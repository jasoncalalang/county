package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.NONE;
import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toList;

import io.quarkus.panache.common.Sort;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.AuditChanges;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.Money;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.SellingUnitRules;

/**
 * What each selling unit of a product costs on a price tier. A price is guarded by its product's
 * lock: every write takes it exclusively, so a placement reading the price under the product's
 * share lock reads a committed one (ADR 0013).
 */
@ApplicationScoped
public class TierPrices {
  @Inject AuditLog auditLog;
  @Inject Clock clock;
  @Inject SellingUnits sellingUnits;
  @Inject Tenants tenants;

  /** The tier with the prices of every product's variants on it, active products first. */
  @Transactional
  public Results.TierPrices list(String subject, long tierId) {
    long tenant = tenants.of(subject).id;
    return prices(tier(tenant, tierId));
  }

  private Results.TierPrices prices(PriceTier tier) {
    List<Product> products =
        Product.list("tenantId", Sort.descending("active").and("id"), tier.tenantId);
    // After the products: one added between the two reads has no selling units in an earlier one.
    var sold = sellingUnits.ofAll(tier.tenantId);
    var prices = SellingUnitTierPrice.onTier(tier.tenantId, tier.id);
    return new Results.TierPrices(
        tier.id,
        tier.name,
        tier.active,
        products.stream()
            .flatMap(
                p ->
                    byVariant(sold.get(p.id))
                        .filter(TierPrices::priced)
                        .map(units -> prices(p, units, prices)))
            .toList());
  }

  /** What a product is sold by, a list for each of its variants: they come variant by variant. */
  private static Stream<List<Results.SellingUnit>> byVariant(List<Results.SellingUnit> sold) {
    return sold.stream()
        .collect(groupingBy(Results.SellingUnit::variantId, LinkedHashMap::new, toList()))
        .values()
        .stream();
  }

  /** Whether a variant has a unit with a price: one with none was never for sale. */
  private static boolean priced(List<Results.SellingUnit> sold) {
    return sold.stream().anyMatch(s -> !SellingUnitRules.unpriced(s.price()));
  }

  /** One variant's row: its base unit's prices, with those of its bigger units inside. */
  private static Results.TierProductPrice prices(
      Product product, List<Results.SellingUnit> sold, Map<Long, BigDecimal> prices) {
    var base = sold.getFirst();
    return new Results.TierProductPrice(
        product.id,
        product.name,
        base.variantId(),
        base.variantLabel(),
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

  /** The product, locked for writing. */
  private static Product locked(Caller caller, long id) {
    return Product.inTenant(caller.tenantId(), id, PESSIMISTIC_WRITE)
        .orElseThrow(Refusal::notFound);
  }

  /** Sets the price of one of the product's selling units on the tier. */
  @Transactional
  public Results.TierPrices set(
      String subject, long productId, long sellingUnitId, long tierId, BigDecimal submitted) {
    var caller = tenants.caller(subject);
    long tenant = caller.tenantId();
    var sellingUnit = sellingUnits.of(locked(caller, productId), sellingUnitId);
    var tier = tier(tenant, tierId);
    if (SellingUnitRules.unpriced(sellingUnit.price()))
      throw Refusal.conflict("Give this unit a price first");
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
    auditLog.recordIfChanged(
        caller,
        Times.now(clock),
        Audit.Action.TIER_PRICE_SET,
        Audit.Target.tierPrice(productId, sellingUnit.id(), tierId),
        AuditChanges.tierPrice(before, price));
    return prices(tier);
  }

  /** Takes the price of one of the product's selling units off the tier. */
  @Transactional
  public void clear(String subject, long productId, long sellingUnitId, long tierId) {
    var caller = tenants.caller(subject);
    long tenant = caller.tenantId();
    var sellingUnit = sellingUnits.of(locked(caller, productId), sellingUnitId);
    tier(tenant, tierId);
    var existing = SellingUnitTierPrice.of(tenant, sellingUnit.id(), tierId);
    BigDecimal cleared = existing.map(p -> p.price).orElse(null);
    existing.ifPresent(SellingUnitTierPrice::delete);
    SellingUnitTierPrice.flush();
    auditLog.recordIfChanged(
        caller,
        Times.now(clock),
        Audit.Action.TIER_PRICE_CLEARED,
        Audit.Target.tierPrice(productId, sellingUnit.id(), tierId),
        AuditChanges.tierPrice(cleared, null));
  }
}
