package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.util.List;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.StockRules;

/** What the business reads of its stock (ADR 0023). The tenant comes from the verified subject. */
@ApplicationScoped
public class StockLists {
  @Inject StockLevels levels;
  @Inject Tenants tenants;

  private static final String ROWS =
      "select v, p, u.name, s from ProductVariant v"
          + " join Product p on p.tenantId = v.tenantId and p.id = v.productId"
          + " join Unit u on u.tenantId = p.tenantId and u.id = p.unitId"
          + " join StockLevel s on s.tenantId = v.tenantId and s.variantId = v.id"
          + " where v.tenantId = :tenant";

  private static final String TRACKED = " and p.stockTracked = true";
  private static final String AFTER =
      " and (p.id > :keyProduct or p.id = :keyProduct and v.id > :keyVariant)";
  private static final String ORDER = " order by p.id, v.id";

  /** A page of the variants of tracked products, retired ones too, by product then variant. */
  @Transactional
  public Results.Page<Results.StockRow, Paging.StockKey> page(
      String subject, Paging.Request<Paging.StockKey> request) {
    long tenant = tenants.caller(subject).tenantId();
    var after = request.after();
    var query =
        ProductVariant.getEntityManager()
            .createQuery(
                ROWS + TRACKED + (after.isPresent() ? AFTER : "") + ORDER, Object[].class)
            .setParameter("tenant", tenant)
            .setMaxResults(request.limit() + 1);
    after.ifPresent(
        key ->
            query
                .setParameter("keyProduct", key.productId())
                .setParameter("keyVariant", key.variantId()));
    return Paging.page(
        query.getResultList(),
        request.limit(),
        page -> rows(tenant, page),
        last -> new Paging.StockKey(((Product) last[1]).id, ((ProductVariant) last[0]).id));
  }

  /** The stock of a product's variants, retired ones too, whether it is tracked or not. */
  @Transactional
  public Results.ProductStock product(String subject, long productId) {
    return of(
        Product.<Product>find(
                "tenantId = ?1 and id = ?2", tenants.caller(subject).tenantId(), productId)
            .firstResultOptional()
            .orElseThrow(Refusal::notFound));
  }

  /** The same of a product already read, in the transaction of its service. */
  Results.ProductStock of(Product product) {
    var unit = Unit.<Unit>findById(product.unitId);
    return new Results.ProductStock(
        product.id,
        product.name,
        product.stockTracked,
        unit.name,
        unit.fractional,
        rows(
            product.tenantId,
            ProductVariant.getEntityManager()
                .createQuery(ROWS + " and p.id = :product" + ORDER, Object[].class)
                .setParameter("tenant", product.tenantId)
                .setParameter("product", product.id)
                .getResultList()));
  }

  private List<Results.StockRow> rows(long tenant, List<Object[]> read) {
    var committed =
        levels.committed(tenant, read.stream().map(row -> ((ProductVariant) row[0]).id).toList());
    return read.stream()
        .map(
            row -> {
              var variant = (ProductVariant) row[0];
              return row(
                  variant,
                  (Product) row[1],
                  (String) row[2],
                  (StockLevel) row[3],
                  committed.getOrDefault(variant.id, BigDecimal.ZERO));
            })
        .toList();
  }

  private static Results.StockRow row(
      ProductVariant variant,
      Product product,
      String unit,
      StockLevel level,
      BigDecimal committed) {
    return new Results.StockRow(
        variant.id,
        product.id,
        product.name,
        variant.label,
        unit,
        product.active && variant.active,
        level.onHand,
        committed,
        StockRules.available(level.onHand, committed));
  }
}
