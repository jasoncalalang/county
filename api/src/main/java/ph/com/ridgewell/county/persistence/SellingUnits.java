package ph.com.ridgewell.county.persistence;

import jakarta.enterprise.context.ApplicationScoped;

/** The units a product is sold by: its base unit, and bigger ones that contain several of it. */
@ApplicationScoped
public class SellingUnits {
  /** Gives a new product its variant and its base selling unit, at the product's unit and price. */
  void addBase(Product product) {
    var variant = new ProductVariant();
    variant.tenantId = product.tenantId;
    variant.productId = product.id;
    variant.persist();
    var base = new SellingUnit();
    base.tenantId = product.tenantId;
    base.variantId = variant.id;
    base.unitId = product.unitId;
    base.contains = 1;
    base.price = product.price;
    base.persist();
    SellingUnit.flush();
  }
}
