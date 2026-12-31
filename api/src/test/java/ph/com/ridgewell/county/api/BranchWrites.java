package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static ph.com.ridgewell.county.api.StockApi.opening;

import io.restassured.response.Response;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * Every write whose body may name a branch (plan PI15, A-K2 and A-I1), good but for the branch,
 * which each is given as JSON, or not at all.
 */
record BranchWrites(StockShop shop, long supplier, long pack) {
  /**
   * A write, and the field an error of its branch is on. The body is given what it does to the
   * object that may name the branch. It is sent as it is written: {@link StockApi} would add a
   * branch to one that names none.
   */
  record Write(
      String name,
      String field,
      String method,
      String path,
      Function<UnaryOperator<String>, String> body) {
    /** Sends it with the branch, given as JSON. */
    Response send(String branch) {
      return sent(object -> "{\"branchId\":" + branch + "," + object.substring(1));
    }

    /** Sends it with no {@code branchId} at all. */
    Response sendWithoutBranch() {
      return sent(object -> object);
    }

    private Response sent(UnaryOperator<String> branch) {
      return given()
          .basePath("")
          .contentType("application/json")
          .body(body.apply(branch))
          .request(method, path);
    }
  }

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

  List<Write> all() {
    return List.of(
        new Write(
            "adjust",
            "branchId",
            "POST",
            "/api/stock/" + shop.loose() + "/adjustments",
            named -> named.apply(StockApi.adjustment("received", "2", null, UUID.randomUUID()))),
        new Write(
            "count",
            "branchId",
            "POST",
            "/api/stock/" + shop.small() + "/counts",
            named -> named.apply(StockApi.counted("39", "40", null, UUID.randomUUID()))),
        new Write(
            "reorder point",
            "branchId",
            "PUT",
            "/api/stock/" + shop.small() + "/reorder-point",
            named -> named.apply("{\"reorderPoint\":5}")),
        new Write(
            "receive into a lot",
            "branchId",
            "POST",
            "/api/stock/" + shop.small() + "/lots",
            named ->
                named.apply(LotApi.receipt("received", "2", "A1", null, null, UUID.randomUUID()))),
        new Write(
            "sort",
            "branchId",
            "POST",
            "/api/stock/" + shop.small() + "/sorts",
            named -> named.apply(LotApi.sorting("2", "A1", null, null, UUID.randomUUID()))),
        new Write(
            "start",
            "counts[0].branchId",
            "POST",
            "/api/products/" + shop.puto() + "/stock-tracking/start",
            named -> "{\"counts\":[" + named.apply(opening(shop.plain(), "5", "0")) + "]}"),
        new Write(
            "made",
            "branchId",
            "POST",
            "/api/production-runs",
            named -> named.apply(ProductionApi.made(shop.loose(), "2"))),
        new Write(
            "purchase order",
            "branchId",
            "POST",
            "/api/purchase-orders",
            named ->
                named.apply(
                    "{\"supplierId\":"
                        + supplier
                        + ",\"lines\":[{\"variantId\":"
                        + shop.plain()
                        + ",\"unitId\":"
                        + pack
                        + ",\"contains\":1,\"quantity\":2,\"cost\":5}],\"idempotencyKey\":\""
                        + UUID.randomUUID()
                        + "\"}")),
        new Write(
            "reseller",
            "branchId",
            "POST",
            "/api/resellers",
            named -> named.apply(ImportFixtures.reseller("Lito", "+639171234569"))),
        new Write(
            "import of resellers",
            "branchId",
            "POST",
            "/api/imports/resellers",
            named ->
                named.apply(
                    ImportFixtures.body(
                        UUID.randomUUID(), ImportFixtures.reseller("Mila", "+639171234570")))));
  }

  /** Moves the loose longganisa from a branch or to one, the other end being this one. */
  List<Write> ofTransfer(long other) {
    return List.of(end("fromBranchId", "toBranchId", other), end("toBranchId", "fromBranchId", other));
  }

  private Write end(String field, String otherField, long other) {
    return new Write(
        "transfer, " + field,
        field,
        "POST",
        "/api/stock/transfers",
        named ->
            named
                .apply(
                    "{\""
                        + otherField
                        + "\":"
                        + other
                        + ",\"lines\":["
                        + TransferApi.line(shop.loose(), "2")
                        + "],\"idempotencyKey\":\""
                        + UUID.randomUUID()
                        + "\"}")
                .replace("\"branchId\"", "\"" + field + "\""));
  }

  /** Those that may leave the branch out while there is one: what they write, by their name. */
  static final Map<String, String> CREATES =
      Map.of(
          "made",
          "production_run",
          "purchase order",
          "purchase_order",
          "reseller",
          "reseller",
          "import of resellers",
          "reseller");

  List<Write> creates() {
    return all().stream().filter(write -> CREATES.containsKey(write.name())).toList();
  }

  /** Those of the stock, which always say where. */
  List<Write> ofStock() {
    return all().stream().filter(write -> !CREATES.containsKey(write.name())).toList();
  }

  List<Object> stored(Connection c) throws SQLException {
    List<Object> stored = ProductionApi.stored(c, shop);
    for (String table : List.of("purchase_order", "purchase_order_line", "stock_transfer"))
      stored.addAll(
          TestSql.rows(
              c, "SELECT * FROM " + table + " WHERE tenant_id = ? ORDER BY id", shop.tenant()));
    stored.addAll(
        TestSql.rows(
            c,
            "SELECT r::text AS r FROM reseller r WHERE tenant_id = ? ORDER BY id",
            shop.tenant()));
    stored.addAll(
        TestSql.rows(
            c, "SELECT * FROM import_batch WHERE tenant_id = ? ORDER BY id", shop.tenant()));
    stored.add(
        TestSql.one(
            c, "SELECT next_purchase_number AS n FROM business WHERE id = ?", shop.tenant()));
    return stored;
  }
}
