package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;

/** The requests of the recipe tests, as the signed-in caller. */
final class RecipeApi {
  private RecipeApi() {}

  /** A product that is not for sale, on the unit that has this id. */
  static String notForSale(String name, long unit) {
    return "{\"name\":\"" + name + "\",\"unitId\":" + unit + "}";
  }

  static Response createNotForSale(String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .post("/api/products/not-for-sale");
  }

  static String path(long product, long variant) {
    return "/api/products/" + product + "/variants/" + variant + "/recipe";
  }

  static Response recipe(long product, long variant) {
    return given().basePath("").get(path(product, variant));
  }
}
