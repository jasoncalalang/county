package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.TypedQuery;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.domain.OrderRules;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.Role;
import ph.com.ridgewell.county.domain.StockRules;
import ph.com.ridgewell.county.domain.Wire;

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

  // The order and the people are joined for what they are called now.
  private static final String MOVEMENTS =
      "select m, o.number, u.displayName, b.ownerUserId from StockMovement m"
          + " join Business b on b.id = m.tenantId"
          + " join AppUser u on u.id = m.actorUserId"
          + " left join SalesOrder o on o.tenantId = m.tenantId and o.id = m.orderId"
          + " where m.tenantId = :tenant";

  /** Left out otherwise: a reason of a later release, which this one may be rolled back from. */
  private static final List<String> KNOWN =
      Arrays.stream(StockRules.Reason.values()).map(StockRules.Reason::wire).toList();

  private static final int MAX_OPEN = 50;
  private static final String OPEN_ORDERS =
      "select o.id, o.number, (select r.name from Reseller r where r.tenantId = :tenant and"
          + " r.id = o.resellerId), o.deliveryDate, o.status, sum(l.baseQuantity)"
          + StockLevels.HOLDING
          + " group by o.id, o.number, o.resellerId, o.deliveryDate, o.status"
          + " order by o.deliveryDate, o.number";

  private static final String TRACKED = " and p.stockTracked = true";
  // StockRules.low of a tracked variant, said again for the database to page by.
  private static final String LOW =
      " and p.active = true and v.active = true and s.onHand - coalesce((select"
          + " sum(line.baseQuantity) from OrderLine line join SalesOrder o on o.tenantId ="
          + " line.tenantId and o.id = line.orderId join SellingUnit sold on sold.tenantId ="
          + " line.tenantId and sold.id = line.sellingUnitId where line.tenantId = v.tenantId and"
          + " sold.variantId = v.id and o.status in :holding), 0) <= s.reorderPoint";
  private static final String AFTER =
      " and (p.id > :keyProduct or p.id = :keyProduct and v.id > :keyVariant)";
  private static final String ORDER = " order by p.id, v.id";

  /**
   * A page of the variants of tracked products, by product then variant: retired ones too, or only
   * the ones to order again.
   */
  @Transactional
  public Results.Page<Results.StockRow, Paging.StockKey> page(
      String subject, boolean onlyLow, Paging.Request<Paging.StockKey> request) {
    long tenant = tenants.caller(subject).tenantId();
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
    if (onlyLow) query.setParameter("holding", SalesOrder.OPEN);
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

  /** A page of what changed the stock of a variant, newest first, whether it is tracked now or not. */
  @Transactional
  public Results.Page<Results.StockMovement, Paging.MovementKey> movements(
      String subject, long variantId, Paging.Request<Paging.MovementKey> request) {
    long tenant = tenants.caller(subject).tenantId();
    ProductVariant.productOf(tenant, variantId).orElseThrow(Refusal::notFound);
    var after = request.after();
    var query =
        StockMovement.getEntityManager()
            .createQuery(
                MOVEMENTS
                    + " and m.variantId = :variant and m.reason in :known"
                    + (after.isPresent() ? " and m.id < :keyId" : "")
                    + " order by m.id desc",
                Object[].class)
            .setParameter("tenant", tenant)
            .setParameter("variant", variantId)
            .setParameter("known", KNOWN)
            .setMaxResults(request.limit() + 1);
    after.ifPresent(key -> query.setParameter("keyId", key.id()));
    return Paging.page(
        query.getResultList(),
        request.limit(),
        page -> page.stream().map(StockLists::movement).toList(),
        last -> new Paging.MovementKey(((StockMovement) last[0]).id));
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
        (String) row[2],
        (LocalDate) row[3],
        Wire.parse(OrderRules.Status.class, (String) row[4]),
        (BigDecimal) row[5]);
  }

  /** The row of a level this transaction holds. */
  Results.StockRow of(StockLevel level) {
    return variant(level.tenantId, level.variantId);
  }

  /** What a movement of this transaction left of its variant, and the movement. */
  Results.StockChange change(StockMovement movement) {
    return new Results.StockChange(
        variant(movement.tenantId, movement.variantId),
        movement(
            StockMovement.getEntityManager()
                .createQuery(MOVEMENTS + " and m.id = :movement", Object[].class)
                .setParameter("tenant", movement.tenantId)
                .setParameter("movement", movement.id)
                .getSingleResult()));
  }

  private Results.StockRow variant(long tenant, long variantId) {
    return rows(
            tenant,
            ProductVariant.getEntityManager()
                .createQuery(ROWS + " and v.id = :variant", Object[].class)
                .setParameter("tenant", tenant)
                .setParameter("variant", variantId)
                .getResultList())
        .getFirst();
  }

  private static Results.StockMovement movement(Object[] row) {
    var m = (StockMovement) row[0];
    return new Results.StockMovement(
        m.id,
        m.at,
        Wire.parse(StockRules.Reason.class, m.reason),
        m.change,
        m.onHandAfter,
        m.note,
        m.orderId,
        (Long) row[1],
        (String) row[2],
        m.actorUserId == (Long) row[3] ? Role.OWNER : Role.STAFF);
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
    var available = StockRules.available(level.onHand, committed);
    return new Results.StockRow(
        variant.id,
        product.id,
        product.name,
        variant.label,
        unit,
        product.active && variant.active,
        level.onHand,
        committed,
        available,
        level.reorderPoint,
        StockRules.low(
            product.stockTracked, product.active, variant.active, level.reorderPoint, available));
  }
}
