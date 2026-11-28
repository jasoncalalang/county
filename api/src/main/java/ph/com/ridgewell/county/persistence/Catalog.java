package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

import io.quarkus.panache.common.Sort;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.math.RoundingMode;
import java.util.List;
import ph.com.ridgewell.county.api.*;
import ph.com.ridgewell.county.domain.Refusal;

/** The owner's products. */
@ApplicationScoped
public class Catalog {
  @Inject Tenants tenants;
  @Transactional
  public List<Views.Product> products(String subject) {
    return Product.<Product>list(
            "tenantId", Sort.descending("active").and("id"), tenants.of(subject).id)
        .stream()
        .map(Catalog::view)
        .toList();
  }

  @Transactional
  public Views.Product createProduct(String subject, Inputs.Product input) {
    var product = new Product();
    product.tenantId = tenants.of(subject).id;
    product.active = input.active() == null || input.active();
    return save(product, input);
  }

  @Transactional
  public Views.Product updateProduct(String subject, long id, Inputs.Product input) {
    long tenant = tenants.of(subject).id;
    // Exclusive lock: a placement reading this product waits for the edit to commit.
    var product =
        Product.inTenant(tenant, id, PESSIMISTIC_WRITE)
            .orElseThrow(() -> Refusal.notFound());
    if (!product.unit.equals(input.unit())
        && OrderLine.count("tenantId = ?1 and productId = ?2", tenant, id) > 0)
      throw Refusal.conflict("Unit cannot change after ordering");
    if (input.active() != null) product.active = input.active();
    return save(product, input);
  }

  private static Views.Product save(Product product, Inputs.Product input) {
    product.name = input.name().trim();
    product.unit = input.unit();
    product.price = input.price().setScale(2, RoundingMode.UNNECESSARY);
    product.persist();
    Product.flush();
    return view(product);
  }

  private static Views.Product view(Product p) {
    return new Views.Product(p.id, p.name, p.unit, p.price, p.active);
  }
}
