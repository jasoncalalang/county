package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;

/** The requests of the stock tests, as the signed-in caller. */
final class StockApi {
  private StockApi() {}

  static Response ofProduct(long product) {
    return given().basePath("").get("/api/products/" + product + "/stock");
  }

  /** The figures of a product's variants, by variant, as {@code "label onHand committed available"}. */
  static java.util.List<String> figures(Response productStock) {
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
