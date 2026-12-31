package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;
import java.util.Arrays;
import java.util.stream.Collectors;
import ph.com.ridgewell.county.api.RecipeShop.Part;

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
    return recipe(product, variant, "");
  }

  static Response recipe(long product, long variant, String query) {
    return given().basePath("").get(path(product, variant) + query);
  }

  /** A recipe that makes this much from these. */
  static String made(String yield, Part... parts) {
    return "{\"yield\":"
        + yield
        + ",\"lines\":"
        + Arrays.stream(parts)
            .map(
                p ->
                    "{\"ingredientVariantId\":"
                        + p.ingredient()
                        + ",\"quantity\":"
                        + p.quantity()
                        + "}")
            .collect(Collectors.joining(",", "[", "]"))
        + "}";
  }

  static Response save(long product, long variant, String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .put(path(product, variant));
  }

  static Response remove(long product, long variant) {
    return given().basePath("").delete(path(product, variant));
  }
}
