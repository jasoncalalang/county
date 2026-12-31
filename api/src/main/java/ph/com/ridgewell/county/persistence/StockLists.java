package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.TypedQuery;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.StockRules;
import ph.com.ridgewell.county.domain.Wire;

/** What the business reads of its stock (ADR 0023). The tenant comes from the verified subject. */
@ApplicationScoped
public class StockLists {
  @Inject Clock clock;
  @Inject StockLevels levels;
  @Inject StockLots lots;
  @Inject ReceivingLists receiving;
  @Inject Tenants tenants;

  private static final String ROWS =
      "select v, p, u.name, s from ProductVariant v"
          + " join Product p on p.tenantId = v.tenantId and p.id = v.productId"
          + " join Unit u on u.tenantId = p.tenantId and u.id = p.unitId"
          + " join StockLevel s on s.tenantId = v.tenantId and s.variantId = v.id"
          + " where v.tenantId = :tenant";

  private static final int MAX_OPEN = 50;
  private static final String OPEN_ORDERS =
      "select o.id, o.number, o.branchId, (select r.name from Reseller r where r.tenantId = :tenant and"
          + " r.id = o.resellerId), o.deliveryDate, o.status, sum(l.baseQuantity)"
          + StockLevels.HOLDING
          + " group by o.id, o.number, o.branchId, o.resellerId, o.deliveryDate, o.status"
          + " order by o.deliveryDate, o.number";

  private static final String TRACKED = " and p.stockTracked = true";
  // StockRules.low of a tracked variant, said again for the database to page by.
  private static final String LOW =
      " and p.active = true and v.active = true and s.onHand - coalesce((select"
          + " sum(t.onHand) from StockLot t where t.tenantId = s.tenantId and t.levelId = s.id and "
          + StockLots.EXPIRED
          + "), 0) - coalesce((select sum(line.baseQuantity) from OrderLine line join SalesOrder o on o.tenantId ="
          + " line.tenantId and o.id = line.orderId join SellingUnit sold on sold.tenantId ="
          + " line.tenantId and sold.id = line.sellingUnitId where line.tenantId = v.tenantId and"
          + " sold.variantId = v.id and o.branchId = s.branchId and o.status in :holding), 0) <= s.reorderPoint";
  private static final String AFTER =
      " and (p.id > :keyProduct or p.id = :keyProduct and (v.id > :keyVariant or v.id = :keyVariant"
          + " and s.branchId > :keyBranch))";
  private static final String ORDER = " order by p.id, v.id, s.branchId";

  /**
   * A page of the variants of tracked products, by product, then variant, then branch: retired ones
   * too, or only the ones to order again.
   */
  @Transactional
  public Results.Page<Results.StockRow, Paging.StockKey> page(
      String subject, boolean onlyLow, Paging.Request<Paging.StockKey> request) {
    long tenant = tenants.caller(subject).tenantId();
    var today = today();
    var after = request.after();
    var query =
        ProductVariant.getEntityManager()
            .createQuery(
                ROWS
                    + TRACKED
                    + (onlyLow ? LOW : "")
                    + (after.isPresent() ? AFTER : "")
                    + ORDER,
                Object[].class)
            .setParameter("tenant", tenant)
            .setMaxResults(request.limit() + 1);
    if (onlyLow) query.setParameter("holding", SalesOrder.OPEN).setParameter("today", today);
    after.ifPresent(
        key ->
            query
                .setParameter("keyProduct", key.productId())
                .setParameter("keyVariant", key.variantId())
                .setParameter("keyBranch", key.branchId()));
    return Paging.page(
        query.getResultList(),
        request.limit(),
        page -> rows(tenant, page, today),
        last ->
            new Paging.StockKey(
                ((Product) last[1]).id,
                ((ProductVariant) last[0]).id,
                ((StockLevel) last[3]).branchId));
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
        product.lotsTracked,
        unit.name,
        unit.fractional,
        rows(
            product.tenantId,
            ProductVariant.getEntityManager()
                .createQuery(ROWS + " and p.id = :product" + ORDER, Object[].class)
                .setParameter("tenant", product.tenantId)
                .setParameter("product", product.id)
                .getResultList(),
            today()));
  }

  /** The placed and confirmed orders that hold a variant: how many, and the first to deliver. */
  @Transactional
  public Results.OpenOrders openOrders(String subject, long variantId) {
    long tenant = tenants.caller(subject).tenantId();
    ProductVariant.productOf(tenant, variantId).orElseThrow(Refusal::notFound);
    long count =
        holding("select count(distinct o.id)" + StockLevels.HOLDING, Long.class, tenant, variantId)
            .getSingleResult();
    var first = holding(OPEN_ORDERS, Object[].class, tenant, variantId).setMaxResults(MAX_OPEN);
    return new Results.OpenOrders(
        count, first.getResultList().stream().map(StockLists::openOrder).toList());
  }

  private static <T> TypedQuery<T> holding(
      String query, Class<T> result, long tenant, long variantId) {
    return OrderLine.getEntityManager()
        .createQuery(query, result)
        .setParameter("tenant", tenant)
        .setParameter("variants", List.of(variantId))
        .setParameter("holding", SalesOrder.OPEN);
  }

  private static Results.OpenOrder openOrder(Object[] row) {
    return new Results.OpenOrder(
        (Long) row[0],
        (Long) row[1],
        (Long) row[2],
        (String) row[3],
        (LocalDate) row[4],
        Wire.parse(OrderRules.Status.class, (String) row[5]),
        (BigDecimal) row[6]);
  }

  /** The row of a level this transaction holds. */
  Results.StockRow of(StockLevel level) {
    return levels(level.tenantId, List.of(level.id)).getFirst();
  }

  /** The row of the level a movement changed. */
  Results.StockRow of(StockMovement movement) {
    return of(
        StockLevel.<StockLevel>find(
                "tenantId = ?1 and variantId = ?2 and branchId = ?3",
                movement.tenantId,
                movement.variantId,
                movement.branchId)
            .singleResult());
  }

  /** The rows of these levels, by product, then variant, then branch. */
  List<Results.StockRow> levels(long tenant, List<Long> levels) {
    return rows(
        tenant,
        ProductVariant.getEntityManager()
            .createQuery(ROWS + " and s.id in :levels" + ORDER, Object[].class)
            .setParameter("tenant", tenant)
            .setParameter("levels", levels)
            .getResultList(),
        today());
  }

  private LocalDate today() {
    return Quotes.today(Times.now(clock));
  }

  private List<Results.StockRow> rows(long tenant, List<Object[]> read, LocalDate today) {
    var variants = read.stream().map(row -> ((ProductVariant) row[0]).id).toList();
    var held = read.stream().map(row -> (StockLevel) row[3]).toList();
    var committed = levels.committed(tenant, held);
    var inLots = lots.inLots(tenant, held);
    var expired = lots.expired(tenant, held, today);
    var onOrder = receiving.onOrder(tenant, variants);
    return read.stream()
        .map(
            row -> {
              var variant = (ProductVariant) row[0];
              var level = (StockLevel) row[3];
              return row(
                  variant,
                  (Product) row[1],
                  (String) row[2],
                  level,
                  committed.getOrDefault(level.id, BigDecimal.ZERO),
                  inLots.getOrDefault(level.id, BigDecimal.ZERO),
                  expired.getOrDefault(level.id, BigDecimal.ZERO),
                  onOrder.getOrDefault(variant.id, BigDecimal.ZERO));
            })
        .toList();
  }

  private static Results.StockRow row(
      ProductVariant variant,
      Product product,
      String unit,
      StockLevel level,
      BigDecimal committed,
      BigDecimal inLots,
      BigDecimal expired,
      BigDecimal onOrder) {
    var available = StockRules.available(level.onHand, expired, committed);
    return new Results.StockRow(
        variant.id,
        level.branchId,
        product.id,
        product.name,
        variant.label,
        unit,
        product.active && variant.active,
        product.lotsTracked,
        level.onHand,
        level.onHand.subtract(inLots),
        expired,
        committed,
        available,
        level.reorderPoint,
        StockRules.low(
            product.stockTracked, product.active, variant.active, level.reorderPoint, available),
        onOrder);
  }
}
