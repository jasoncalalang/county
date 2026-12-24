package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import ph.com.ridgewell.county.domain.Results;

/**
 * The units a product is sold by: its base unit, and bigger ones that contain several of it. They
 * hang on a variant of the product; the base unit of a product is that of its first variant.
 *
 * <p>They are guarded by their product's lock (ADR 0013). They are read as values, never as
 * entities, so that a read after a lock or a save always sees the row as it is stored.
 */
@ApplicationScoped
public class SellingUnits {
  /** The selling units {@code s} of the products named, each with its unit {@code u}. */
  private static final String OF_PRODUCTS =
      "select v.productId, s.id, u.id, u.name, u.fractional, s.contains, s.price, s.active"
          + " from ProductVariant v"
          + " join SellingUnit s on s.tenantId = v.tenantId and s.variantId = v.id"
          + " join Unit u on u.tenantId = s.tenantId and u.id = s.unitId"
          + " where v.tenantId = :tenant and v.productId in :products";

  /** The base unit of a product's first variant. */
  private static final String FIRST_BASE =
      "s.contains = 1 and v.id = (select min(w.id) from ProductVariant w"
          + " where w.tenantId = v.tenantId and w.productId = v.productId)";

  private static final String BASE_FIRST =
      " order by case when " + FIRST_BASE + " then 0 else 1 end, s.id";

  /** Gives a new product its variant and its base selling unit, on the product's unit. */
  Results.SellingUnit addBase(Product product, Unit unit, BigDecimal price) {
    var variant = new ProductVariant();
    variant.tenantId = product.tenantId;
    variant.productId = product.id;
    variant.persist();
    var base = new SellingUnit();
    base.tenantId = product.tenantId;
    base.variantId = variant.id;
    base.unitId = unit.id;
    base.contains = 1;
    base.price = price;
    base.persist();
    SellingUnit.flush();
    return view(base, unit);
  }

  /** Moves a product's base unit to this price, and every base of the product to this unit. */
  void moveBase(Product product, Unit unit, BigDecimal price) {
    SellingUnit.update(
        "price = ?1 where tenantId = ?2 and id = ?3", price, product.tenantId, base(product).id());
    SellingUnit.update(
        "unitId = ?1 where tenantId = ?2 and contains = 1 and variantId in"
            + " (select v.id from ProductVariant v where v.tenantId = ?2 and v.productId = ?3)",
        unit.id,
        product.tenantId,
        product.id);
  }

  private Results.SellingUnit base(Product product) {
    return of(product).getFirst();
  }

  /** The selling units of a product, retired ones too: its base unit, then the others by id. */
  List<Results.SellingUnit> of(Product product) {
    return of(product.tenantId, List.of(product.id)).get(product.id);
  }

  /** The same for each of these products of the business, by product. */
  Map<Long, List<Results.SellingUnit>> of(long tenantId, Collection<Long> products) {
    Map<Long, List<Results.SellingUnit>> byProduct = new HashMap<>();
    if (products.isEmpty()) return byProduct;
    SellingUnit.getEntityManager()
        .createQuery(OF_PRODUCTS + BASE_FIRST, Object[].class)
        .setParameter("tenant", tenantId)
        .setParameter("products", products)
        .getResultList()
        .forEach(
            row ->
                byProduct
                    .computeIfAbsent((Long) row[0], id -> new ArrayList<>())
                    .add(
                        new Results.SellingUnit(
                            (Long) row[1],
                            (Long) row[2],
                            (String) row[3],
                            (Boolean) row[4],
                            (Integer) row[5],
                            (BigDecimal) row[6],
                            (Boolean) row[7])));
    return byProduct;
  }

  private static Results.SellingUnit view(SellingUnit s, Unit u) {
    return new Results.SellingUnit(
        s.id, u.id, u.name, u.fractional, s.contains, s.price, s.active);
  }
}
