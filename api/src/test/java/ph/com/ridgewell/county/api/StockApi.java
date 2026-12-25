package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;
import java.util.List;

/** The requests of the stock tests, as the signed-in caller. */
final class StockApi {
  private StockApi() {}

  static Response ofProduct(long product) {
    return given().basePath("").get("/api/products/" + product + "/stock");
  }

  private static Response post(String path, String body) {
    return given().basePath("").contentType("application/json").body(body).post(path);
  }

  /** Starts to track a product: one {@link #opening} for each of its variants. */
  static Response start(long product, String... openings) {
    return post(
        "/api/products/" + product + "/stock-tracking/start",
        "{\"counts\":[" + String.join(",", openings) + "]}");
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

  /** The figures of a product's variants, by variant, as {@code "label onHand committed available"}. */
  static List<String> figures(Response productStock) {
    return productStock
        .then()
        .statusCode(200)
        .extract()
        .jsonPath()
        .getList(
            "variants.collect { it.variantLabel + ' ' + it.onHand + ' ' + it.committed + ' ' +"
                + " it.available }",
            String.class);
  }
}
