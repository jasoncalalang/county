package ph.com.ridgewell.county.persistence;

import static jakarta.persistence.LockModeType.NONE;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.util.List;
import ph.com.ridgewell.county.domain.Refusal;
import ph.com.ridgewell.county.domain.Results;

/**
 * What the variants of the business are made of (plan PI13), one level deep. A recipe is guarded by
 * the lock of its variant's product (ADR 0013).
 */
@ApplicationScoped
public class Recipes {
  @Inject Tenants tenants;

  private static final String LINES =
      "select l, v, p, u from RecipeLine l"
          + " join ProductVariant v on v.tenantId = l.tenantId and v.id = l.ingredientVariantId"
          + " join Product p on p.tenantId = v.tenantId and p.id = v.productId"
          + " join Unit u on u.tenantId = p.tenantId and u.id = p.unitId"
          + " where l.tenantId = :tenant and l.madeVariantId = :made"
          + " order by p.id, v.id";

  /** The recipe of a product's variant, retired or not: with no yield and no line for none. */
  @Transactional
  public Results.Recipe of(String subject, long productId, long variantId) {
    long tenant = tenants.caller(subject).tenantId();
    var product = Product.inTenant(tenant, productId, NONE).orElseThrow(Refusal::notFound);
    return view(product, ProductVariant.of(product, variantId).orElseThrow(Refusal::notFound));
  }

  private static Results.Recipe view(Product product, ProductVariant made) {
    var unit = Unit.<Unit>findById(product.unitId);
    var recipe =
        Recipe.<Recipe>find("tenantId = ?1 and variantId = ?2", made.tenantId, made.id)
            .firstResultOptional();
    return new Results.Recipe(
        product.id,
        made.id,
        product.name,
        made.label,
        unit.name,
        unit.fractional,
        recipe.map(r -> r.yield).orElse(null),
        lines(made));
  }

  private static List<Results.RecipeLine> lines(ProductVariant made) {
    return RecipeLine.getEntityManager()
        .createQuery(LINES, Object[].class)
        .setParameter("tenant", made.tenantId)
        .setParameter("made", made.id)
        .getResultStream()
        .map(
            row ->
                line(
                    (RecipeLine) row[0],
                    (ProductVariant) row[1],
                    (Product) row[2],
                    (Unit) row[3]))
        .toList();
  }

  private static Results.RecipeLine line(
      RecipeLine line, ProductVariant variant, Product product, Unit unit) {
    return new Results.RecipeLine(
        variant.id,
        product.id,
        product.name,
        variant.label,
        unit.name,
        unit.fractional,
        line.quantity,
        product.active && variant.active);
  }
}
