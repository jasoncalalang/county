package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;
import java.util.List;
import java.util.stream.Stream;

/** Every operation whose address may name a branch (plan PI15, B-V1 and B-I2), good but for it. */
final class BranchQueries {
  private BranchQueries() {}

  /** The path may have a query of its own, and the body is null for none. */
  record Query(String name, String method, String path, String body) {
    /** Sends it with the branch, as it is written in the address. */
    Response send(Object branch) {
      return sent(path + (path.contains("?") ? "&" : "?") + "branchId=" + branch);
    }

    Response sendWithoutBranch() {
      return sent(path);
    }

    private Response sent(String address) {
      var request = given().basePath("").urlEncodingEnabled(false);
      if (body != null) request.contentType("application/json").body(body);
      return request.request(method, address);
    }
  }

  private static final String CALENDAR = "/api/settings/delivery-calendar";

  /** Those of the settings and the delivery calendar; the last opens the day another closes. */
  static List<Query> ofCalendar(String day) {
    return List.of(
        new Query("settings", "GET", "/api/settings", null),
        new Query(
            "save settings",
            "PUT",
            "/api/settings",
            "{\"name\":\"Shop\",\"cutoff\":\"13:00\",\"deliveryDays\":[1,3]}"),
        new Query(
            "preview", "GET", "/api/settings/preview?cutoff=16:00&deliveryDays=1", null),
        new Query("calendar", "GET", CALENDAR, null),
        new Query(
            "save cut-offs",
            "PUT",
            CALENDAR + "/cutoffs",
            "{\"cutoffs\":[{\"day\":5,\"cutoff\":\"12:00\"}]}"),
        new Query("close a day", "PUT", CALENDAR + "/blackouts/" + day, "{\"label\":\"Fiesta\"}"),
        new Query("open a day", "DELETE", CALENDAR + "/blackouts/" + day, null));
  }

  /** Those of the stock: the lists, and what is read of one variant. */
  static List<Query> ofStock(StockShop s) {
    String variant = "/api/stock/" + s.small();
    return List.of(
        new Query("stock", "GET", "/api/stock", null),
        new Query("stock of a product", "GET", "/api/products/" + s.tocino() + "/stock", null),
        new Query("movements", "GET", variant + "/movements", null),
        new Query("open orders", "GET", variant + "/open-orders", null),
        new Query("lots", "GET", variant + "/lots", null));
  }

  /** Those of what is to be made and what was: the day, the list of runs and a recipe. */
  static List<Query> ofProduction(StockShop s, String day) {
    return List.of(
        new Query("day to make", "GET", "/api/production-run?date=" + day, null),
        new Query("runs", "GET", "/api/production-runs", null),
        new Query(
            "recipe",
            "GET",
            "/api/products/" + s.tocino() + "/variants/" + s.small() + "/recipe",
            null));
  }

  /** Those of what is to come and of what expires. */
  static List<Query> ofGoods() {
    return List.of(
        new Query("receiving", "GET", "/api/receiving", null),
        new Query("expiring", "GET", "/api/lots/expiring?days=7", null));
  }

  /** Those of the orders. */
  static List<Query> ofOrders() {
    return List.of(
        new Query("orders", "GET", "/api/orders", null),
        new Query("order counts", "GET", "/api/orders/counts", null));
  }

  /** The four files, of a month. */
  static List<Query> ofFiles() {
    return Stream.of("orders", "sales-by-reseller", "sales-by-product", "sales-by-date")
        .map(
            name ->
                new Query(
                    "file of " + name,
                    "GET",
                    "/api/exports/" + name + "?from=2026-12-01&to=2026-12-31",
                    null))
        .toList();
  }

  static List<Query> all(StockShop s, String day) {
    return Stream.of(ofCalendar(day), ofStock(s), ofProduction(s, day), ofGoods(), ofOrders(), ofFiles())
        .flatMap(List::stream)
        .toList();
  }
}
