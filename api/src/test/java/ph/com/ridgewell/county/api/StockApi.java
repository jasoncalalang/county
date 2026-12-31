package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/** The requests of the stock tests, as the signed-in caller. */
final class StockApi {
  private StockApi() {}

  static Response ofProduct(long product) {
    return ofProduct(product, "");
  }

  static Response ofProduct(long product, String query) {
    return given().basePath("").get("/api/products/" + product + "/stock" + query);
  }

  private static Response post(String path, String body) {
    return given().basePath("").contentType("application/json").body(body).post(path);
  }

  /**
   * A body as the dashboard sends it: with the branch of the row it shows, which here is the first
   * of any product of the caller's own. One that says a branch is sent as it is, and so is that of
   * a caller who has no product to show.
   */
  static String shown(String body) {
    if (body.contains("\"branchId\"") || !body.startsWith("{")) return body;
    var products = given().basePath("").get("/api/products?limit=1");
    Integer product = products.statusCode() == 200 ? products.path("items[0].id") : null;
    if (product == null) return body;
    return at(((Number) ofProduct(product).path("variants[0].branchId")).longValue(), body);
  }

  /** Starts to track a product: one {@link #opening} for each of its variants. */
  static Response start(long product, String... openings) {
    return post(
        "/api/products/" + product + "/stock-tracking/start",
        "{\"counts\":["
            + String.join(",", Stream.of(openings).map(StockApi::shown).toList())
            + "]}");
  }

  static Response stop(long product) {
    return post("/api/products/" + product + "/stock-tracking/stop", "");
  }

  /** What was counted of a variant, and what the dialog said was promised of it. */
  static String opening(long variant, String counted, String expectedCommitted) {
    return "{\"variantId\":"
        + variant
        + ",\"counted\":"
        + counted
        + ",\"expectedCommitted\":"
        + expectedCommitted
        + "}";
  }

  /** An adjustment by hand under a key: {@code note} is null for none. */
  static String adjustment(String reason, String quantity, String note, UUID key) {
    return "{\"reason\":\""
        + reason
        + "\",\"quantity\":"
        + quantity
        + (note == null ? "" : ",\"note\":\"" + note + "\"")
        + ",\"idempotencyKey\":\""
        + key
        + "\"}";
  }

  /** The same body, naming the branch. */
  static String at(long branch, String body) {
    return "{\"branchId\":" + branch + (body.equals("{}") ? "" : ",") + body.substring(1);
  }

  static Response adjust(long variant, String body) {
    return post("/api/stock/" + variant + "/adjustments", shown(body));
  }

  /** The same with no note and a key of its own. */
  static Response adjust(long variant, String reason, String quantity) {
    return adjust(variant, adjustment(reason, quantity, null, UUID.randomUUID()));
  }

  /** A count under a key, with what was shown as on hand: {@code note} is null for none. */
  static String counted(String counted, String expectedOnHand, String note, UUID key) {
    return "{\"counted\":"
        + counted
        + ",\"expectedOnHand\":"
        + expectedOnHand
        + (note == null ? "" : ",\"note\":\"" + note + "\"")
        + ",\"idempotencyKey\":\""
        + key
        + "\"}";
  }

  static Response count(long variant, String body) {
    return post("/api/stock/" + variant + "/counts", shown(body));
  }

  /** The same with no note and a key of its own. */
  static Response count(long variant, String counted, String expectedOnHand) {
    return count(variant, counted(counted, expectedOnHand, null, UUID.randomUUID()));
  }

  /** Sets a variant's reorder point, or clears it with {@code "null"}. */
  static Response reorderAt(long variant, String point) {
    return reorder(variant, "{\"reorderPoint\":" + point + "}");
  }

  static Response reorder(long variant, String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(shown(body))
        .put("/api/stock/" + variant + "/reorder-point");
  }

  static Response movements(long variant, String query) {
    return given().basePath("").get("/api/stock/" + variant + "/movements" + query);
  }

  static Response openOrders(long variant) {
    return openOrders(variant, "");
  }

  static Response openOrders(long variant, String query) {
    return given().basePath("").get("/api/stock/" + variant + "/open-orders" + query);
  }

  /** An action of the business on an order: confirm, cancel, deliver or mark-paid. */
  static Response onOrder(long order, String action) {
    return post("/api/orders/" + order + "/" + action, action.equals("deliver") ? "{\"paid\":false}" : "");
  }

  static Response list(String query) {
    return given().basePath("").get("/api/stock" + query);
  }

  /** The figures of a product's variants, by variant, as {@code "label onHand committed available"}. */
  static List<String> figures(Response productStock) {
    return figures(productStock, "variants");
  }

  /** The same of a page of the stock list. */
  static List<String> page(Response list) {
    return figures(list, "items");
  }

  private static List<String> figures(Response response, String rows) {
    return response
        .then()
        .statusCode(200)
        .extract()
        .jsonPath()
        .getList(
            rows
                + ".collect { it.variantLabel + ' ' + it.onHand + ' ' + it.committed + ' ' +"
                + " it.available }",
            String.class);
  }
}
