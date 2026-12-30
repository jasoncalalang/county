package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * The shop of {@link StockShop} that makes its Tocino: Pork and Sugar by the Kilo, Casing by the pc
 * and Vinegar by the Kilo go into it, none of them for sale. Everything it keeps stock of but the
 * Vinegar is tracked, at nothing on hand.
 */
record RecipeShop(
    StockShop shop, Ingredient pork, Ingredient sugar, Ingredient casing, Ingredient vinegar) {

  /** A product that is not for sale, with its variant and the selling unit that has no price. */
  record Ingredient(long product, long variant, long unit) {}

  static RecipeShop make(Connection c, String subject) throws SQLException {
    var shop = StockShop.make(c, subject);
    StockShop.track(c, shop.small(), "0");
    var made =
        new RecipeShop(
            shop,
            notForSale(c, shop.tenant(), "Pork", "kg"),
            notForSale(c, shop.tenant(), "Sugar", "kg"),
            notForSale(c, shop.tenant(), "Casing", "pc"),
            notForSale(c, shop.tenant(), "Vinegar", "kg"));
    for (var tracked : new Ingredient[] {made.pork(), made.sugar(), made.casing()})
      StockShop.track(c, tracked.variant(), "0");
    return made;
  }

  /** A product as its creation stores it when it is not for sale, on the unit with this code. */
  static Ingredient notForSale(Connection c, long tenant, String name, String code)
      throws SQLException {
    long product = CatalogFixtures.product(c, tenant, name, code, "1");
    long unit = SellingUnitFixtures.base(c, product);
    TestSql.execute(c, "UPDATE selling_unit SET price = 0, active = false WHERE id = ?", unit);
    return new Ingredient(product, CatalogFixtures.firstVariant(c, product), unit);
  }

  long tenant() {
    return shop.tenant();
  }
}
