package ph.com.ridgewell.county.persistence;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.*;
import java.util.Optional;

/**
 * One of the sizes or kinds a product comes in, which its selling units hang on. Every product has
 * one, made with it; the label is empty while that is the only one the owner knows of.
 */
@Entity
@Table(name = "product_variant")
public class ProductVariant extends PanacheEntityBase {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  public Long id;

  @Column(name = "tenant_id")
  public long tenantId;

  @Column(name = "product_id")
  public long productId;

  public String label = "";
  public boolean active = true;

  /** The variant of the product that has this id, retired or not. */
  static Optional<ProductVariant> of(Product product, long id) {
    return find("tenantId = ?1 and productId = ?2 and id = ?3", product.tenantId, product.id, id)
        .firstResultOptional();
  }
}
