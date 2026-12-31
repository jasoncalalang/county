package ph.com.ridgewell.county.api;

import static ph.com.ridgewell.county.api.StockApi.opening;

import io.restassured.response.Response;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/**
 * Every write whose body may name a branch (plan PI15, A-K2 and A-I1), good but for the branch, which
 * each is given as JSON.
 */
record BranchWrites(StockShop shop, long supplier, long pack) {
  /** A write, and the field an error of its branch is on. */
  record Write(String name, String field, Function<String, Response> send) {}

  /**
   * A shop that tracks tocino by lot, with 40 of the 250 g in none, and longganisa with 7 kg; puto is
   * not tracked.
   */
  static BranchWrites make(Connection c, String subject) throws SQLException {
    var shop = StockShop.make(c, subject);
    StockShop.track(c, shop.small(), "40");
    StockShop.track(c, shop.loose(), "7");
    StockShop.lots(c, shop.tocino());
    return new BranchWrites(
        shop,
        PurchaseFixtures.supplier(c, shop.tenant(), "Acme"),
        UnitFixtures.seeded(c, shop.tenant(), "pack"));
  }

  private static String at(String branch, String body) {
    return "{\"branchId\":" + branch + "," + body.substring(1);
  }

  List<Write> all() {
    return List.of(
        new Write(
            "adjust",
            "branchId",
            branch ->
                StockApi.adjust(
                    shop.loose(),
                    at(
                        branch,
                        StockApi.adjustment("received", "2", null, UUID.randomUUID())))),
        new Write(
            "count",
            "branchId",
            branch ->
                StockApi.count(
                    shop.small(),
                    at(branch, StockApi.counted("39", "40", null, UUID.randomUUID())))),
        new Write(
            "reorder point",
            "branchId",
            branch -> StockApi.reorder(shop.small(), at(branch, "{\"reorderPoint\":5}"))),
        new Write(
            "receive into a lot",
            "branchId",
            branch ->
                LotApi.receive(
                    shop.small(),
                    at(
                        branch,
                        LotApi.receipt("received", "2", "A1", null, null, UUID.randomUUID())))),
        new Write(
            "sort",
            "branchId",
            branch ->
                LotApi.sort(
                    shop.small(),
                    at(branch, LotApi.sorting("2", "A1", null, null, UUID.randomUUID())))),
        new Write(
            "start",
            "counts[0].branchId",
            branch -> StockApi.start(shop.puto(), at(branch, opening(shop.plain(), "5", "0")))),
        new Write(
            "made",
            "branchId",
            branch -> ProductionApi.record(at(branch, ProductionApi.made(shop.loose(), "2")))),
        new Write(
            "purchase order",
            "branchId",
            branch ->
                PurchaseApi.createOrder(
                    at(
                        branch,
                        "{\"supplierId\":"
                            + supplier
                            + ",\"lines\":[{\"variantId\":"
                            + shop.plain()
                            + ",\"unitId\":"
                            + pack
                            + ",\"contains\":1,\"quantity\":2,\"cost\":5}],\"idempotencyKey\":\""
                            + UUID.randomUUID()
                            + "\"}"))));
  }

  List<Object> stored(Connection c) throws SQLException {
    List<Object> stored = ProductionApi.stored(c, shop);
    for (String table : List.of("purchase_order", "purchase_order_line"))
      stored.addAll(
          TestSql.rows(
              c, "SELECT * FROM " + table + " WHERE tenant_id = ? ORDER BY id", shop.tenant()));
    stored.add(
        TestSql.one(
            c, "SELECT next_purchase_number AS n FROM business WHERE id = ?", shop.tenant()));
    return stored;
  }
}
