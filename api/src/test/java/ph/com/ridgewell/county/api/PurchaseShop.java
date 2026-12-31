package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The shop of {@link StockShop} that buys: Flour by the Kilo, which is not for sale, and whatever it
 * sells, by the Sack or the Case beside the units of its own, from Acme.
 */
record PurchaseShop(
    StockShop shop,
    RecipeShop.Ingredient flour,
    long pack,
    long kilo,
    long sack,
    long crate,
    long supplier) {

  static PurchaseShop make(Connection c, String subject) throws SQLException {
    var shop = StockShop.make(c, subject);
    long tenant = shop.tenant();
    return new PurchaseShop(
        shop,
        RecipeShop.notForSale(c, tenant, "Flour", "kg"),
        UnitFixtures.seeded(c, tenant, "pack"),
        UnitFixtures.seeded(c, tenant, "kg"),
        UnitFixtures.unit(c, tenant, "Sack", false),
        TestSql.id(
            TestSql.one(c, "SELECT id FROM unit WHERE tenant_id = ? AND name = 'Case'", tenant)),
        PurchaseFixtures.supplier(c, tenant, "Acme"));
  }

  long tenant() {
    return shop.tenant();
  }

  /** Everything a purchase order's operations could write in this business. */
  List<Object> stored(Connection c) throws SQLException {
    List<Object> stored = new ArrayList<>();
    for (String table :
        List.of(
            "supplier",
            "purchase_order",
            "purchase_order_line",
            "purchase_receipt",
            "purchase_receipt_line",
            "stock_level",
            "stock_lot",
            "stock_movement",
            "audit_entry"))
      stored.addAll(
          TestSql.rows(c, "SELECT * FROM " + table + " WHERE tenant_id = ? ORDER BY id", tenant()));
    stored.add(
        TestSql.one(c, "SELECT next_purchase_number AS n FROM business WHERE id = ?", tenant()));
    return stored;
  }

  /** 10 Sack of 25 Kilo of Flour at 1,250.50 each: 12,505.00. */
  Map<String, Object> tenSacks() {
    return PurchaseApi.line(flour.variant(), sack, 25, "10", "1250.50");
  }
}
