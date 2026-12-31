package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;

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

  /** What a batch takes of an ingredient. */
  record Part(long ingredient, String quantity) {}

  static Part part(long ingredient, String quantity) {
    return new Part(ingredient, quantity);
  }

  /** The recipe of a variant, which makes this much from these; its id. */
  static long recipe(Connection c, long made, String yield, Part... parts) throws SQLException {
    long recipe =
        TestSql.id(
            TestSql.one(
                c,
                "INSERT INTO recipe(tenant_id,variant_id,yield) SELECT tenant_id, id, ?::numeric"
                    + " FROM product_variant WHERE id = ? RETURNING id",
                yield,
                made));
    for (var part : parts)
      TestSql.execute(
          c,
          "INSERT INTO recipe_line(tenant_id,recipe_id,made_variant_id,ingredient_variant_id,"
              + "quantity) SELECT tenant_id, id, variant_id, ?, ?::numeric FROM recipe WHERE id = ?",
          part.ingredient(),
          part.quantity(),
          recipe);
    return recipe;
  }

  /** What this person made of a variant, today and of nothing that went in; its id. */
  static long run(Connection c, long made, long actor, String produced) throws SQLException {
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO production_run(tenant_id,branch_id,variant_id,product_name,variant_label,"
                + "unit_name,produced,actor_user_id,at,idempotency_key) SELECT v.tenant_id, "
                + TestSql.firstBranch("v.tenant_id")
                + ", v.id, p.name,"
                + " v.label, u.name, ?::numeric, ?, now(), ? FROM product_variant v JOIN product p"
                + " ON p.id = v.product_id JOIN unit u ON u.id = p.unit_id WHERE v.id = ?"
                + " RETURNING id",
            produced,
            actor,
            UUID.randomUUID(),
            made));
  }

  /** The same at a branch, for the orders of a day such as {@code 2027-02-14}. */
  static void runFor(Connection c, long branch, String day, long made, long actor, String produced)
      throws SQLException {
    TestSql.execute(
        c,
        "INSERT INTO production_run(tenant_id,branch_id,for_date,variant_id,product_name,"
            + "variant_label,unit_name,produced,actor_user_id,at,idempotency_key) SELECT"
            + " v.tenant_id, ?, ?::date, v.id, p.name, v.label, u.name, ?::numeric, ?, now(), ?"
            + " FROM product_variant v JOIN product p ON p.id = v.product_id JOIN unit u ON u.id ="
            + " p.unit_id WHERE v.id = ?",
        branch,
        day,
        produced,
        actor,
        UUID.randomUUID(),
        made);
  }

  /** Has 48 Pack of the 250 g made from 10 Kilo of Pork, 1.5 of Sugar and 50 pc of Casing. */
  long tocino(Connection c) throws SQLException {
    return recipe(
        c,
        shop.small(),
        "48",
        part(casing.variant(), "50"),
        part(pork.variant(), "10"),
        part(sugar.variant(), "1.5"));
  }
}
