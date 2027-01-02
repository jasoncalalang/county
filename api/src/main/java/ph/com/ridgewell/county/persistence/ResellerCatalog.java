package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.NONE;

import io.quarkus.panache.common.Sort;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import ph.com.ridgewell.county.domain.Manila;
import ph.com.ridgewell.county.domain.Results;

/**
 * The price list a reseller sees through a link: the active products with the units each is sold
 * by at the reseller's prices, its minimum and what the reseller has already ordered for the
 * delivery date shown, and the reseller's recent orders.
 */
@ApplicationScoped
public class ResellerCatalog {
  @Inject Branches branches;
  @Inject Clock clock;
  @Inject DeliverySchedule schedule;
  @Inject OrderMinimums minimums;
  @Inject OrderWindows windows;
  @Inject ResellerLinks links;
  @Inject SellingUnits sellingUnits;
  @Inject Variants variants;

  @Transactional
  public Results.Catalog catalog(String token) {
    var reseller = links.resolve(token, NONE);
    Business business = Business.findById(reseller.tenantId);
    Instant now = Times.now(clock);
    var calendar = schedule.of(branches.of(reseller), reseller, now);
    LocalDate deliveryDate = calendar.dateFor(now, Manila.ZONE);
    var window = windows.state(business, now);
    return new Results.Catalog(
        business.name,
        reseller.name,
        deliveryDate,
        calendar.cutoffAt(now, Manila.ZONE),
        window.open(),
        window.opensAt(),
        window.closesAt(),
        products(reseller, deliveryDate),
        recentOrders(reseller));
  }

  private List<Results.CatalogProduct> products(Reseller reseller, LocalDate deliveryDate) {
    List<Product> active =
        Product.list("tenantId = ?1 and active = true", Sort.by("id"), reseller.tenantId);
    // After the products: one added between the two reads has no selling units in an earlier one.
    var sold = sellingUnits.ofAll(reseller.tenantId);
    var retired = variants.retired(reseller.tenantId);
    Predicate<Results.SellingUnit> orderable =
        s -> s.active() && !retired.contains(s.variantId());
    var products =
        active.stream().filter(p -> sold.get(p.id).stream().anyMatch(orderable)).toList();
    Map<Long, BigDecimal> tierPrices = tierPrices(reseller);
    Map<Long, BigDecimal> ordered =
        minimums.ordered(reseller, deliveryDate, products.stream().map(p -> p.id).toList());
    return products.stream()
        .map(
            p ->
                view(
                    p,
                    sold.get(p.id),
                    orderable,
                    tierPrices,
                    ordered.getOrDefault(p.id, BigDecimal.ZERO)))
        .toList();
  }

  private static Results.CatalogProduct view(
      Product p,
      List<Results.SellingUnit> sold,
      Predicate<Results.SellingUnit> orderable,
      Map<Long, BigDecimal> tierPrices,
      BigDecimal ordered) {
    var base = sold.getFirst();
    return new Results.CatalogProduct(
        p.id,
        p.name,
        base.unit(),
        base.fractional(),
        p.minOrderQuantity,
        ordered,
        sold.stream()
            .filter(orderable)
            .map(
                s ->
                    new Results.CatalogSellingUnit(
                        s.id(),
                        s.variantId(),
                        s.variantLabel(),
                        s.unit(),
                        s.fractional(),
                        s.contains(),
                        tierPrices.getOrDefault(s.id(), s.price())))
            .toList());
  }

  /** The prices of a reseller's tier by selling unit, empty when the reseller has no tier. */
  private static Map<Long, BigDecimal> tierPrices(Reseller reseller) {
    return reseller.priceTierId == null
        ? Map.of()
        : SellingUnitTierPrice.onTier(reseller.tenantId, reseller.priceTierId);
  }

  private static List<Results.RecentOrder> recentOrders(Reseller reseller) {
    return SalesOrder.<SalesOrder>find(
            "tenantId = ?1 and resellerId = ?2",
            Sort.descending("placedAt", "id"),
            reseller.tenantId,
            reseller.id)
        .range(0, 9)
        .list()
        .stream()
        .map(
            o ->
                new Results.RecentOrder(
                    o.id, o.number, o.deliveryDate, o.total, o.currentStatus(), o.placedAt))
        .toList();
  }
}
