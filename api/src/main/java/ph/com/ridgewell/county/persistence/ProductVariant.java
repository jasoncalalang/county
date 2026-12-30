package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * One of the sizes or kinds a product comes in, which its selling units hang on. Every product has
 * one, made with it; the label is empty while that is the only one the owner knows of.
 */
@Entity
@Table(name = "product_variant")
public class ProductVariant extends PanacheEntityBase {
  /** The variant {@code v} an order line {@code l} is of, for a query over both. */
  static final String OF_ORDER_LINE =
      " join SellingUnit s on s.tenantId = l.tenantId and s.id = l.sellingUnitId"
          + " join ProductVariant v on v.tenantId = s.tenantId and v.id = s.variantId";

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "product_id")
  public long productId;

  public String label = "";
  public boolean active = true;

  /**
   * The product of a variant of the business, which never changes, so no lock is needed. Only that
   * is read: the variant itself is still to be read after the product's lock.
   */
  static Optional<Long> productOf(long tenantId, long id) {
    return getEntityManager()
        .createQuery(
            "select v.productId from ProductVariant v where v.tenantId = ?1 and v.id = ?2",
            Long.class)
        .setParameter(1, tenantId)
        .setParameter(2, id)
        .getResultStream()
        .findFirst();
  }

  /** The variant of the product that has this id, retired or not. */
  static Optional<ProductVariant> of(Product product, long id) {
    return find("tenantId = ?1 and productId = ?2 and id = ?3", product.tenantId, product.id, id)
        .firstResultOptional();
  }

  /** The ids of a product's variants, retired ones too. */
  static Set<Long> idsOf(Product product) {
    return ProductVariant.<ProductVariant>list(
            "tenantId = ?1 and productId = ?2", product.tenantId, product.id)
        .stream()
        .map(v -> v.id)
        .collect(Collectors.toSet());
  }
}
