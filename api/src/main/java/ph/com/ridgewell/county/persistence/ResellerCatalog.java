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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import ph.com.ridgewell.county.domain.Results;

/**
 * The price list a reseller sees through a link: the active products at the reseller's prices,
 * each with its minimum and what the reseller has already ordered for the delivery date shown,
 * and the reseller's recent orders.
 */
@ApplicationScoped
public class ResellerCatalog {
  @Inject Clock clock;
  @Inject DeliverySchedule schedule;
  @Inject OrderMinimums minimums;
  @Inject OrderWindows windows;
  @Inject ResellerLinks links;

  private static final String PRODUCTS =
      "select p, u from Product p join Unit u on u.tenantId = p.tenantId and u.id = p.unitId"
          + " where p.tenantId = :tenant and p.active = true order by p.id";

  @Transactional
  public Results.Catalog catalog(String token) {
    var reseller = links.resolve(token, NONE);
    Business business = Business.findById(reseller.tenantId);
    Instant now = Times.now(clock);
    var calendar = schedule.of(business, reseller, now);
    LocalDate deliveryDate = calendar.dateFor(now, Orders.ZONE);
    var window = windows.state(business, now);
    return new Results.Catalog(
        business.name,
        reseller.name,
        deliveryDate,
        calendar.cutoffAt(now, Orders.ZONE),
        window.open(),
        window.opensAt(),
        window.closesAt(),
        products(reseller, deliveryDate),
        recentOrders(reseller));
  }

  private List<Results.CatalogProduct> products(Reseller reseller, LocalDate deliveryDate) {
    Map<Long, BigDecimal> tierPrices = tierPrices(reseller);
    List<Object[]> products =
        Product.getEntityManager()
            .createQuery(PRODUCTS, Object[].class)
            .setParameter("tenant", reseller.tenantId)
            .getResultList();
    Map<Long, BigDecimal> ordered =
        minimums.ordered(
            reseller, deliveryDate, products.stream().map(row -> ((Product) row[0]).id).toList());
    return products.stream()
        .map(
            row -> {
              var p = (Product) row[0];
              var u = (Unit) row[1];
              return new Results.CatalogProduct(
                  p.id,
                  p.name,
                  u.name,
                  u.fractional,
                  tierPrices.getOrDefault(p.id, p.price),
                  p.minOrderQuantity,
                  ordered.getOrDefault(p.id, BigDecimal.ZERO));
            })
        .toList();
  }

  /** Per-product tier prices for a reseller, empty when the reseller has no tier. */
  private static Map<Long, BigDecimal> tierPrices(Reseller reseller) {
    if (reseller.priceTierId == null) return Map.of();
    Map<Long, BigDecimal> prices = new HashMap<>();
    for (ProductTierPrice p :
        ProductTierPrice.<ProductTierPrice>list(
            "tenantId = ?1 and priceTierId = ?2", reseller.tenantId, reseller.priceTierId))
      prices.put(p.productId, p.price);
    return prices;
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
