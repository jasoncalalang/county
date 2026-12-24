package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.NONE;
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

  /** The tier with every product's prices on it, active products first. */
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
        products.stream().map(p -> prices(p, sold.get(p.id), prices)).toList());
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

  private static Product lockedProduct(Caller caller, long id) {
    return Product.inTenant(caller.tenantId(), id, PESSIMISTIC_WRITE)
        .orElseThrow(Refusal::notFound);
  }

  /** Sets the price of the product's base unit on the tier. */
  @Transactional
  public Results.TierPrices setOnProduct(
      String subject, long productId, long tierId, BigDecimal price) {
    var caller = tenants.caller(subject);
    var product = lockedProduct(caller, productId);
    return set(caller, product, sellingUnits.base(product), tierId, price);
  }

  /** Sets the price of one of the product's selling units on the tier. */
  @Transactional
  public Results.TierPrices setOnSellingUnit(
      String subject, long productId, long sellingUnitId, long tierId, BigDecimal price) {
    var caller = tenants.caller(subject);
    var product = lockedProduct(caller, productId);
    return set(caller, product, sellingUnits.of(product, sellingUnitId), tierId, price);
  }

  /** Takes the price of the product's base unit off the tier. */
  @Transactional
  public void clearOnProduct(String subject, long productId, long tierId) {
    var caller = tenants.caller(subject);
    var product = lockedProduct(caller, productId);
    clear(caller, product, sellingUnits.base(product), tierId);
  }

  /** Takes the price of one of the product's selling units off the tier. */
  @Transactional
  public void clearOnSellingUnit(
      String subject, long productId, long sellingUnitId, long tierId) {
    var caller = tenants.caller(subject);
    var product = lockedProduct(caller, productId);
    clear(caller, product, sellingUnits.of(product, sellingUnitId), tierId);
  }

  private Results.TierPrices set(
      Caller caller,
      Product product,
      Results.SellingUnit sellingUnit,
      long tierId,
      BigDecimal submitted) {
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
}
