package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.List;
import ph.com.ridgewell.county.domain.Audit;
import ph.com.ridgewell.county.domain.AuditChanges;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Requests;
import ph.com.ridgewell.county.domain.Results;
import ph.com.ridgewell.county.domain.Unit;

/** The owner's products. */
@ApplicationScoped
public class Catalog {
  @Inject AuditLog auditLog;
  @Inject Clock clock;
  @Inject Tenants tenants;

  private static final String PRODUCTS = "from Product p where p.tenantId = :tenant";
  private static final String SEARCH = " and " + Search.matches("p.name");
  private static final String AFTER =
      " and (p.active = :keyActive and p.id > :keyId or p.active < :keyActive)";
  private static final String ORDER = " order by p.active desc, p.id";

  /** Active products first, then by id: a page of those whose name has the search text, if any. */
  @Transactional
  public Results.Page<Results.Product, Paging.ProductKey> products(
      String subject, Paging.Request<Paging.ProductKey> request) {
    var after = request.after();
    var search = request.search();
    var query =
        Product.getEntityManager()
            .createQuery(
                PRODUCTS + (search.isPresent() ? SEARCH : "") + (after.isPresent() ? AFTER : "") + ORDER,
                Product.class)
            .setParameter("tenant", tenants.of(subject).id)
            .setMaxResults(request.limit() + 1);
    Search.bind(query, search);
    after.ifPresent(
        key -> query.setParameter("keyActive", key.active()).setParameter("keyId", key.id()));
    return Paging.page(
        query.getResultList(),
        request.limit(),
        page -> page.stream().map(Catalog::view).toList(),
        last -> new Paging.ProductKey(last.active, last.id));
  }

  @Transactional
  public Results.Product createProduct(String subject, Requests.Product input) {
    var caller = tenants.caller(subject);
    var product = new Product();
    product.tenantId = caller.tenantId();
    product.active = input.active() == null || input.active();
    var saved = save(product, input);
    auditLog.record(
        caller,
        Times.now(clock),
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
    var before = view(product);
    if (!product.unit.equals(input.unit())
        && OrderLine.count("tenantId = ?1 and productId = ?2", tenant, id) > 0)
      throw Refusal.conflict("Unit cannot change after ordering");
    if (input.active() != null) product.active = input.active();
    var saved = save(product, input);
    // Read after the product lock: a save that waited records when it got the row.
    auditLog.recordIfChanged(
        caller,
        Times.now(clock),
        Audit.Action.PRODUCT_UPDATED,
        Audit.Target.product(id),
        AuditChanges.product(before, saved));
    return saved;
  }

  /** An omitted minimum keeps the stored one (none on a new product); the unit must allow it. */
  private static BigDecimal minimum(Product product, Requests.Product input) {
    BigDecimal minimum =
        input.minOrderQuantity() == null ? product.minOrderQuantity : input.minOrderQuantity();
    if (!Unit.of(input.unit()).allows(minimum))
      throw Refusal.field(
          "minOrderQuantity", "Use a whole number: this product is sold by the " + input.unit());
    return minimum;
  }

  private static Results.Product save(Product product, Requests.Product input) {
    product.minOrderQuantity = minimum(product, input);
    product.name = input.name().trim();
    product.unit = input.unit();
    product.price = input.price().setScale(2, RoundingMode.UNNECESSARY);
    product.persist();
    Product.flush();
    return view(product);
  }

  private static Results.Product view(Product p) {
    return new Results.Product(p.id, p.name, p.unit, p.price, p.active, p.minOrderQuantity);
  }
}
