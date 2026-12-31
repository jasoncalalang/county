package ph.com.ridgewell.county.api;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A business that sells Tocino in 250 g, by the Pack and by the Case of 24, and in 500 g, by the
 * Pack; Longganisa by the Kilo, which takes fractions; and Puto by the Pack. No stock is tracked.
 * Rosa and Ben buy from it.
 */
record StockShop(
    long tenant,
    long tocino,
    long small,
    long large,
    long smallPack,
    long smallCase,
    long largePack,
    long longganisa,
    long loose,
    long kilo,
    long puto,
    long plain,
    long putoPack,
    long rosa,
    String rosaToken,
    long ben,
    String benToken) {

  static StockShop make(Connection c, String subject) throws SQLException {
    long tenant = TestOwners.createBusiness(c, subject);
    UnitFixtures.rename(c, UnitFixtures.seeded(c, tenant, "pack"), "Pack");
    UnitFixtures.rename(c, UnitFixtures.seeded(c, tenant, "kg"), "Kilo");
    long tocino = CatalogFixtures.product(c, tenant, "Tocino", "pack", "120");
    long small = CatalogFixtures.firstVariant(c, tocino);
    TestSql.execute(c, "UPDATE product_variant SET label = '250 g' WHERE id = ?", small);
    long large = CatalogFixtures.variant(c, tocino, "500 g", "220");
    long crate = UnitFixtures.unit(c, tenant, "Case", false);
    long smallCase = SellingUnitFixtures.sold(c, small, crate, 24, "2700");
    long longganisa = CatalogFixtures.product(c, tenant, "Longganisa", "kg", "300");
    long puto = CatalogFixtures.product(c, tenant, "Puto", "pack", "50");
    String rosaToken = DiscrepancyFixtures.token();
    String benToken = DiscrepancyFixtures.token();
    return new StockShop(
        tenant,
        tocino,
        small,
        large,
        SellingUnitFixtures.baseOf(c, small),
        smallCase,
        SellingUnitFixtures.baseOf(c, large),
        longganisa,
        CatalogFixtures.firstVariant(c, longganisa),
        SellingUnitFixtures.base(c, longganisa),
        puto,
        CatalogFixtures.firstVariant(c, puto),
        SellingUnitFixtures.base(c, puto),
        reseller(c, tenant, "Rosa", "+639171234567", rosaToken),
        rosaToken,
        reseller(c, tenant, "Ben", "+639171234568", benToken),
        benToken);
  }

  private static long reseller(Connection c, long tenant, String name, String mobile, String token)
      throws SQLException {
    var at = TestSql.atBranch(c, TestSql.firstBranch(tenant));
    return TestSql.id(
        TestSql.one(
            c,
            "INSERT INTO reseller("
                + at.column()
                + "tenant_id,name,mobile,token) VALUES ("
                + at.value()
                + "?,?,?,?) RETURNING id",
            tenant,
            name,
            mobile,
            token));
  }

  /** Tracks a variant's product, with this much of the variant and no movement to show for it. */
  static void track(Connection c, long variant, String onHand) throws SQLException {
    TestSql.execute(
        c,
        "UPDATE product SET stock_tracked = true WHERE id = (SELECT product_id FROM"
            + " product_variant WHERE id = ?)",
        variant);
    TestSql.execute(
        c, "UPDATE stock_level SET on_hand = ?::numeric WHERE variant_id = ?", onHand, variant);
  }

  /** Turns lots on for a product, as the owner would. */
  static void lots(Connection c, long product) throws SQLException {
    TestSql.execute(c, "UPDATE product SET lots_tracked = true WHERE id = ?", product);
  }

  /**
   * Receives a lot of a variant, for null no date: the lot, its movement by the owner, and as much
   * more on hand. A lot of nothing was counted at 0. Its id.
   */
  static long lot(Connection c, long variant, String code, String expiresOn, String onHand)
      throws SQLException {
    long level =
        TestSql.id(
            TestSql.one(c, "SELECT id FROM stock_level WHERE variant_id = ?", variant));
    return lotAt(c, level, code, expiresOn, onHand);
  }

  /** The same of one level. */
  static long lotAt(Connection c, long level, String code, String expiresOn, String onHand)
      throws SQLException {
    TestSql.execute(
        c, "UPDATE stock_level SET on_hand = on_hand + ?::numeric WHERE id = ?", onHand, level);
    long lot =
        TestSql.id(
            TestSql.one(
                c,
                "INSERT INTO stock_lot(tenant_id,level_id,code,expires_on,on_hand,created_at)"
                    + " SELECT tenant_id, id, ?, ?::date, ?::numeric, now() FROM stock_level"
                    + " WHERE id = ? RETURNING id",
                code,
                expiresOn,
                onHand,
                level));
    var at = TestSql.atBranch(c, "l.branch_id");
    TestSql.execute(
        c,
        "INSERT INTO stock_movement("
            + at.column()
            + "tenant_id,variant_id,lot_id,change,on_hand_after,reason,actor_user_id,at) SELECT "
            + at.value()
            + " l.tenant_id, l.variant_id, t.id, t.on_hand, l.on_hand,"
            + " CASE WHEN t.on_hand = 0 THEN 'count' ELSE 'received' END, b.owner_user_id, now()"
            + " FROM stock_lot t JOIN stock_level l ON l.id = t.level_id JOIN business b ON b.id ="
            + " t.tenant_id WHERE t.id = ?",
        lot);
    return lot;
  }

  /**
   * Tracks tocino by lot with 20 of the 250 g on hand, 4 of them in a lot of 13 February 2027 and
   * 5 in one of the 20th, and 6 of the 20 promised; the 500 g has 5, in no lot.
   */
  static void fourOfTwentyGoodToTheThirteenth(Connection c, StockShop s) throws SQLException {
    track(c, s.small(), "11");
    track(c, s.large(), "5");
    lots(c, s.tocino());
    lot(c, s.small(), "B7", "2027-02-13", "4");
    lot(c, s.small(), "A1", "2027-02-20", "5");
    s.order(c, "placed", line(s.smallPack(), "6"));
  }

  /** Receives 50 lots of a variant with 1 in each, L1 to L50; the id of L1. */
  static long fiftyLots(Connection c, long variant) throws SQLException {
    long first = lot(c, variant, "L1", null, "1");
    for (int i = 2; i <= 50; i++) lot(c, variant, "L" + i, null, "1");
    return first;
  }

  /** What moved a variant, oldest first, as {@code "reason change on-hand-after"}. */
  static List<String> movements(Connection c, long variant) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT reason || ' ' || trim_scale(change) || ' ' || trim_scale(on_hand_after) AS m"
                + " FROM stock_movement WHERE variant_id = ? ORDER BY id",
            variant)
        .stream()
        .map(row -> (String) row.get("m"))
        .toList();
  }

  /**
   * How far the figures of a variant are from its movements, as one {@code "level 0"} for each
   * branch and then one {@code "code 0"} for each lot, by id. All are 0 when every change was written down; what is in
   * no lot is what is left of the level, so it needs no figure of its own.
   */
  static List<String> outOfStep(Connection c, long variant) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT w.name || ' ' || trim_scale(w.on_hand - coalesce(w.moved, 0)) AS m FROM ("
                + "SELECT 0 AS id, 'level' AS name, l.on_hand, (SELECT sum(change) FROM"
                + " stock_movement m WHERE m.variant_id = l.variant_id AND m.branch_id ="
                + " l.branch_id) AS moved FROM stock_level l"
                + " WHERE l.variant_id = ? UNION ALL SELECT t.id, t.code, t.on_hand, (SELECT"
                + " sum(change) FROM stock_movement m WHERE m.lot_id = t.id) FROM stock_lot t JOIN"
                + " stock_level l ON l.id = t.level_id WHERE l.variant_id = ?) w ORDER BY w.id",
            variant,
            variant)
        .stream()
        .map(row -> (String) row.get("m"))
        .toList();
  }

  /** What a delivery moved, in that order, as {@code "lot change on-hand-after"}. */
  static List<String> deliveredOf(Connection c, long order) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT coalesce(t.code, 'none') || ' ' || trim_scale(m.change) || ' ' ||"
                + " trim_scale(m.on_hand_after) AS m FROM stock_movement m LEFT JOIN stock_lot t"
                + " ON t.id = m.lot_id WHERE m.order_id = ? AND m.reason = 'delivered' ORDER BY"
                + " m.id",
            order)
        .stream()
        .map(row -> (String) row.get("m"))
        .toList();
  }

  /** Everything a stock operation could write in this business. */
  List<Object> stored(Connection c) throws SQLException {
    List<Object> stored = new ArrayList<>();
    for (String table : List.of("product", "stock_level", "stock_lot", "stock_movement", "audit_entry"))
      stored.addAll(
          TestSql.rows(c, "SELECT * FROM " + table + " WHERE tenant_id = ? ORDER BY id", tenant));
    return stored;
  }

  /** The orders of the business by number, as {@code "number status"}, and the next number. */
  List<String> orderBook(Connection c) throws SQLException {
    List<String> book = new ArrayList<>();
    for (var order :
        TestSql.rows(
            c,
            "SELECT number || ' ' || status AS o FROM sales_order WHERE tenant_id = ? ORDER BY"
                + " number",
            tenant)) book.add((String) order.get("o"));
    var business = TestSql.one(c, "SELECT next_order_number AS n FROM business WHERE id = ?", tenant);
    book.add("next " + business.get("n"));
    return book;
  }

  /** How many of a selling unit an order has. */
  record Line(long sellingUnit, String quantity) {}

  static Line line(long sellingUnit, String quantity) {
    return new Line(sellingUnit, quantity);
  }

  /** An order of Rosa's due tomorrow, written as stored, in this status; its id. */
  long order(Connection c, String status, Line... lines) throws SQLException {
    return order(c, rosa, 1, status, lines);
  }

  /** An order of a reseller's due so many days from today. */
  long order(Connection c, long reseller, int inDays, String status, Line... lines)
      throws SQLException {
    var at = TestSql.atBranch(c, "(SELECT branch_id FROM reseller WHERE id = " + reseller + ")");
    long order =
        TestSql.id(
            TestSql.one(
                c,
                "INSERT INTO sales_order("
                    + at.column()
                    + "tenant_id,reseller_id,number,placed_at,delivery_date,"
                    + "status,total,idempotency_key) SELECT "
                    + at.value()
                    + " ?, ?, coalesce(max(number),0) + 1,"
                    + " now(), current_date + ?, ?, 0, ? FROM sales_order WHERE tenant_id = ?"
                    + " RETURNING id",
                tenant,
                reseller,
                inDays,
                status,
                UUID.randomUUID(),
                tenant));
    for (Line line : lines)
      TestSql.execute(
          c,
          "INSERT INTO order_line(tenant_id,order_id,product_id,product_name,selling_unit_id,"
              + "unit_name,fractional,contains,base_unit_name,variant_label,quantity,price,total)"
              + " SELECT s.tenant_id, ?, p.id, p.name, s.id, u.name, u.fractional, s.contains,"
              + " b.name, v.label, q.n, s.price, round(q.n * s.price, 2) FROM selling_unit s"
              + " JOIN product_variant v ON v.id = s.variant_id JOIN product p ON p.id ="
              + " v.product_id JOIN unit u ON u.id = s.unit_id JOIN unit b ON b.id = p.unit_id,"
              + " (SELECT ?::numeric AS n) q WHERE s.id = ?",
          order,
          line.quantity(),
          line.sellingUnit());
    TestSql.execute(
        c,
        "UPDATE sales_order SET total = (SELECT sum(total) FROM order_line WHERE order_id = ?)"
            + " WHERE id = ?",
        order,
        order);
    return order;
  }
}
