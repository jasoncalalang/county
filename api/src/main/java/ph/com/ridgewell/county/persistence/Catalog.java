package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.AuditChanges;
import ph.com.ridgewell.county.domain.Caller;
import ph.com.ridgewell.county.domain.Money;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.UnitRules;

/** The owner's products. */
@ApplicationScoped
public class Catalog {
  @Inject AuditLog auditLog;
  @Inject Clock clock;
  @Inject SellingUnits sellingUnits;
  @Inject Tenants tenants;
  @Inject Units units;

  private static final String PRODUCTS = "select p from Product p where p.tenantId = :tenant";
  private static final String SEARCH = " and " + Search.matches("p.name");
  private static final String AFTER =
      " and (p.active = :keyActive and p.id > :keyId or p.active < :keyActive)";
  private static final String ORDER = " order by p.active desc, p.id";

  /** Active products first, then by id: a page of those whose name has the search text, if any. */
  @Transactional
  public Results.Page<Results.Product, Paging.ProductKey> products(
      String subject, Paging.Request<Paging.ProductKey> request) {
    long tenant = tenants.of(subject).id;
    var after = request.after();
    var search = request.search();
    var query =
        Product.getEntityManager()
            .createQuery(
                PRODUCTS + (search.isPresent() ? SEARCH : "") + (after.isPresent() ? AFTER : "") + ORDER,
                Product.class)
            .setParameter("tenant", tenant)
            .setMaxResults(request.limit() + 1);
    Search.bind(query, search);
    after.ifPresent(
        key -> query.setParameter("keyActive", key.active()).setParameter("keyId", key.id()));
    return Paging.page(
        query.getResultList(),
        request.limit(),
        page -> views(tenant, page),
        last -> new Paging.ProductKey(last.active, last.id));
  }

  private List<Results.Product> views(long tenant, List<Product> page) {
    var sold = sellingUnits.of(tenant, page.stream().map(p -> p.id).toList());
    return page.stream().map(p -> view(p, sold.get(p.id))).toList();
  }

  @Transactional
  public Results.Product createProduct(String subject, Requests.Product input) {
    return add(tenants.caller(subject), Times.now(clock), input);
  }

  /** Creates and records one product of the caller's business, in the transaction of its service. */
  Results.Product add(Caller caller, Instant at, Requests.Product input) {
    var product = new Product();
    product.tenantId = caller.tenantId();
    product.active = input.active() == null || input.active();
    var unit = unit(product, input.unit());
    write(product, unit, input);
    var saved = view(product, List.of(sellingUnits.addBase(product, unit, Money.price(input.price()))));
    auditLog.record(
        caller,
        at,
        Audit.Action.PRODUCT_CREATED,
        Audit.Target.product(saved.id()),
        AuditChanges.created(saved));
    return saved;
  }

  @Transactional
  public Results.Product updateProduct(String subject, long id, Requests.Product input) {
    var caller = tenants.caller(subject);
    long tenant = caller.tenantId();
    // Exclusive lock: a placement reading this product waits for the edit to commit.
    var product =
        Product.inTenant(tenant, id, PESSIMISTIC_WRITE)
            .orElseThrow(Refusal::notFound);
    var before = view(product, sellingUnits.of(product));
    var unit = unit(product, input.unit());
    if (!unit.id.equals(product.unitId)) checkUnitChange(product, before);
    if (input.active() != null) product.active = input.active();
    // The selling unit before the product's own copy of its price: the trigger that serves the
    // release before selling units then finds the two equal and does nothing.
    sellingUnits.moveBase(product, unit, Money.price(input.price()));
    write(product, unit, input);
    var saved = view(product, sellingUnits.of(product));
    // Read after the product lock: a save that waited records when it got the row.
    auditLog.recordIfChanged(
        caller,
        Times.now(clock),
        Audit.Action.PRODUCT_UPDATED,
        Audit.Target.product(id),
        AuditChanges.product(before, saved));
    return saved;
  }

  /** Refuses another unit once a line or a bigger selling unit, in use or not, counts in this one. */
  private static void checkUnitChange(Product product, Results.Product before) {
    if (onALine(product)) throw Refusal.conflict("Unit cannot change after ordering");
    if (before.sellingUnits().stream().anyMatch(s -> s.contains() > 1))
      throw Refusal.conflict("Base unit cannot change while the product has bigger selling units");
  }

  /** Whether an order or a quote has a line of the product, whose quantity its unit gave meaning. */
  private static boolean onALine(Product product) {
    String lines = "tenantId = ?1 and productId = ?2";
    return OrderLine.count(lines, product.tenantId, product.id) > 0
        || QuoteLine.count(lines, product.tenantId, product.id) > 0;
  }

  /** The unit the input means: one of the business's, retired only if the product is already on it. */
  private Unit unit(Product product, Requests.UnitChoice choice) {
    var unit = units.find(product.tenantId, choice).orElseThrow(Refusal::notFound);
    if (!unit.active && !unit.id.equals(product.unitId))
      throw Refusal.field("unitId", Units.RETIRED);
    return unit;
  }

  /** An omitted minimum keeps the stored one (none on a new product); the unit must allow it. */
  private static BigDecimal minimum(Product product, Unit unit, Requests.Product input) {
    BigDecimal minimum =
        input.minOrderQuantity() == null ? product.minOrderQuantity : input.minOrderQuantity();
    minimumRefusal(unit, minimum)
        .ifPresent(
            message -> {
              throw Refusal.field("minOrderQuantity", message);
            });
    return minimum;
  }

  /** Why a product sold by this unit cannot have this minimum, or nothing when it can. */
  static Optional<String> minimumRefusal(Unit unit, BigDecimal minimum) {
    return UnitRules.allows(unit.fractional, minimum)
        ? Optional.empty()
        : Optional.of("Use a whole number: this product is sold by the " + unit.name);
  }

  /** Stores the product, with the unit's code and the price the release before this one reads. */
  private static void write(Product product, Unit unit, Requests.Product input) {
    product.minOrderQuantity = minimum(product, unit, input);
    product.name = input.name().trim();
    product.unitId = unit.id;
    product.unit = UnitRules.legacyCode(unit.code, unit.fractional);
    product.price = Money.price(input.price());
    product.persist();
    Product.flush();
  }

  /** A product with its selling units; its unit and its price are those of the first, its base. */
  private static Results.Product view(Product p, List<Results.SellingUnit> sold) {
    var base = sold.getFirst();
    return new Results.Product(
        p.id,
        p.name,
        base.unit(),
        base.unitId(),
        base.fractional(),
        base.price(),
        p.active,
        p.minOrderQuantity,
        sold);
  }
}
