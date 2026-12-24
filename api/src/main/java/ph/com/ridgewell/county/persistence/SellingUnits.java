package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.TypedQuery;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.AuditChanges;
import ph.com.ridgewell.county.domain.Money;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.SellingUnitRules;

/**
 * The units a product is sold by: its base unit, and bigger ones that contain several of it. They
 * hang on a variant of the product; the base unit of a product is that of its first variant.
 *
 * <p>They are guarded by their product's lock (ADR 0013). They are read as values, never as
 * entities, so that a read after a lock or a save always sees the row as it is stored.
 */
@ApplicationScoped
public class SellingUnits {
  @Inject AuditLog auditLog;
  @Inject Clock clock;
  @Inject Tenants tenants;
  @Inject Units units;

  /** Why a unit a product is already sold by is not added or restored. */
  private static final String ALREADY_SOLD = "This product is already sold by this unit";

  /** The selling units {@code s} of variants {@code v}, each with its unit {@code u}. */
  private static final String SOLD =
      "select v.productId, s.id, u.id, u.name, u.fractional, s.contains, s.price, s.active"
          + " from ProductVariant v"
          + " join SellingUnit s on s.tenantId = v.tenantId and s.variantId = v.id"
          + " join Unit u on u.tenantId = s.tenantId and u.id = s.unitId"
          + " where v.tenantId = :tenant";

  /** The base unit of a product's first variant. */
  private static final String FIRST_BASE =
      "s.contains = 1 and v.id = (select min(w.id) from ProductVariant w"
          + " where w.tenantId = v.tenantId and w.productId = v.productId)";

  private static final String BASE_FIRST =
      " order by case when " + FIRST_BASE + " then 0 else 1 end, s.id";

  private static final String ITEM =
      "select v.productId, s.id from ProductVariant v"
          + " join SellingUnit s on s.tenantId = v.tenantId and s.variantId = v.id"
          + " where v.tenantId = :tenant and ";

  private static final String CODES =
      "select s.id, u.code from SellingUnit s"
          + " join Unit u on u.tenantId = s.tenantId and u.id = s.unitId"
          + " where s.tenantId = :tenant and s.id in :ids";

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

  /**
   * Adds a bigger unit to a product's first variant, under the product's write lock: of two at once
   * the second sees what the first one added.
   */
  @Transactional
  public Results.SellingUnit add(String subject, long productId, Requests.SellingUnit input) {
    var caller = tenants.caller(subject);
    long tenant = caller.tenantId();
    var product =
        Product.inTenant(tenant, productId, PESSIMISTIC_WRITE).orElseThrow(Refusal::notFound);
    var unit =
        units
            .find(tenant, new Requests.UnitChoice.ById(input.unitId()))
            .orElseThrow(Refusal::notFound);
    var variant = firstVariant(product);
    var sold = of(variant);
    check(unit, sold);
    var bigger = new SellingUnit();
    bigger.tenantId = tenant;
    bigger.variantId = variant.id;
    bigger.unitId = unit.id;
    bigger.contains = input.contains();
    bigger.price = Money.price(input.price());
    bigger.persist();
    SellingUnit.flush();
    var added = view(bigger, unit);
    auditLog.record(
        caller,
        Times.now(clock),
        Audit.Action.SELLING_UNIT_CREATED,
        Audit.Target.sellingUnit(productId, added.id()),
        AuditChanges.created(added));
    return added;
  }

  /**
   * Reprices, retires or restores a selling unit, the base unit too: its price is the product's.
   * What a selling unit contains and its unit never change; another size is another selling unit.
   */
  @Transactional
  public Results.SellingUnit update(
      String subject, long productId, long id, Requests.SellingUnitEdit input) {
    var caller = tenants.caller(subject);
    long tenant = caller.tenantId();
    var product =
        Product.inTenant(tenant, productId, PESSIMISTIC_WRITE).orElseThrow(Refusal::notFound);
    var before = of(product, id);
    boolean active = input.active() == null ? before.active() : input.active();
    if (active && !before.active() && soldBesides(tenant, before))
      throw Refusal.field("active", ALREADY_SOLD);
    BigDecimal price = Money.price(input.price());
    SellingUnit.update(
        "price = ?1, active = ?2 where tenantId = ?3 and id = ?4", price, active, tenant, id);
    if (base(product).id() == id) {
      product.price = price;
      Product.flush();
    }
    var saved = of(product, id);
    auditLog.recordIfChanged(
        caller,
        Times.now(clock),
        Audit.Action.SELLING_UNIT_UPDATED,
        Audit.Target.sellingUnit(productId, id),
        AuditChanges.sellingUnit(before, saved));
    return saved;
  }

  /** A selling unit and its product, by id: what never changes, so no lock is needed. */
  record Item(long productId, long sellingUnitId) {}

  /** What a line of the business names, or 404. */
  Item resolve(long tenantId, Requests.LineItem named) {
    var found =
        switch (named) {
          case Requests.LineItem.OfSellingUnit sellingUnit ->
              items(tenantId, "s.id = :id", sellingUnit.id());
          case Requests.LineItem.BaseOf base ->
              items(tenantId, "v.productId = :id and " + FIRST_BASE, base.productId());
        };
    return found.stream().findFirst().orElseThrow(Refusal::notFound);
  }

  private static List<Item> items(long tenantId, String which, long id) {
    return SellingUnit.getEntityManager()
        .createQuery(ITEM + which, Item.class)
        .setParameter("tenant", tenantId)
        .setParameter("id", id)
        .getResultList();
  }

  /** The code, if it has one, of the unit of each of these selling units of the business. */
  Map<Long, String> codes(long tenantId, Collection<Long> sellingUnits) {
    Map<Long, String> codes = new HashMap<>();
    for (Object[] row :
        SellingUnit.getEntityManager()
            .createQuery(CODES, Object[].class)
            .setParameter("tenant", tenantId)
            .setParameter("ids", sellingUnits)
            .getResultList()) codes.put((Long) row[0], (String) row[1]);
    return codes;
  }

  /** The selling unit of the product that has this id, or 404. */
  Results.SellingUnit of(Product product, long id) {
    return of(product).stream().filter(s -> s.id() == id).findFirst().orElseThrow(Refusal::notFound);
  }

  /** Whether another selling unit of the same variant is in use with the same unit. */
  private static boolean soldBesides(long tenant, Results.SellingUnit retired) {
    return SellingUnit.count(
            "tenantId = ?1 and unitId = ?2 and active = true and variantId ="
                + " (select r.variantId from SellingUnit r where r.id = ?3)",
            tenant,
            retired.unitId(),
            retired.id())
        > 0;
  }

  /** Refuses a unit that cannot be one more bigger unit beside those a variant is sold by. */
  private static void check(Unit unit, List<Results.SellingUnit> sold) {
    var base = sold.getFirst();
    if (!unit.active) throw Refusal.field("unitId", Units.RETIRED);
    if (base.unitId() == unit.id)
      throw Refusal.field("unitId", "This is the product's base unit");
    if (sold.stream().anyMatch(s -> s.active() && s.unitId() == unit.id))
      throw Refusal.field("unitId", ALREADY_SOLD);
    if (!SellingUnitRules.fractionsFit(base.fractional(), unit.fractional))
      throw Refusal.field("unitId", "A unit that takes fractions cannot contain whole units");
    if (sold.size() >= SellingUnitRules.MAX_PER_PRODUCT)
      throw Refusal.conflict(
          "A product has at most " + SellingUnitRules.MAX_PER_PRODUCT + " selling units");
  }

  private static ProductVariant firstVariant(Product product) {
    return ProductVariant.<ProductVariant>find(
            "tenantId = ?1 and productId = ?2 order by id", product.tenantId, product.id)
        .firstResult();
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

  /** The product's base unit: that of its first variant. */
  Results.SellingUnit base(Product product) {
    return of(product).getFirst();
  }

  /** The selling units of a product, retired ones too: its base unit, then the others by id. */
  List<Results.SellingUnit> of(Product product) {
    return of(product.tenantId, List.of(product.id)).get(product.id);
  }

  /** The same for each of these products of the business, by product. */
  Map<Long, List<Results.SellingUnit>> of(long tenantId, Collection<Long> products) {
    return byProduct(sold(tenantId, " and v.productId in :products").setParameter("products", products));
  }

  /** The same for every product of the business. */
  Map<Long, List<Results.SellingUnit>> ofAll(long tenantId) {
    return byProduct(sold(tenantId, ""));
  }

  private static Map<Long, List<Results.SellingUnit>> byProduct(TypedQuery<Object[]> sold) {
    Map<Long, List<Results.SellingUnit>> byProduct = new HashMap<>();
    for (Object[] row : sold.getResultList())
      byProduct.computeIfAbsent((Long) row[0], id -> new ArrayList<>()).add(view(row));
    return byProduct;
  }

  /** The selling units of one variant: its base unit, then the others by id. */
  private static List<Results.SellingUnit> of(ProductVariant variant) {
    return sold(variant.tenantId, " and v.id = :variant")
        .setParameter("variant", variant.id)
        .getResultStream()
        .map(SellingUnits::view)
        .toList();
  }

  private static TypedQuery<Object[]> sold(long tenantId, String which) {
    return SellingUnit.getEntityManager()
        .createQuery(SOLD + which + BASE_FIRST, Object[].class)
        .setParameter("tenant", tenantId);
  }

  private static Results.SellingUnit view(Object[] row) {
    return new Results.SellingUnit(
        (Long) row[1],
        (Long) row[2],
        (String) row[3],
        (Boolean) row[4],
        (Integer) row[5],
        (BigDecimal) row[6],
        (Boolean) row[7]);
  }

  private static Results.SellingUnit view(SellingUnit s, Unit u) {
    return new Results.SellingUnit(
        s.id, u.id, u.name, u.fractional, s.contains, s.price, s.active);
  }
}
