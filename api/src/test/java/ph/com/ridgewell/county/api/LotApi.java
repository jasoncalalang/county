package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;
import java.util.List;

/** The requests of the lot tests, as the signed-in caller. */
final class LotApi {
  private LotApi() {}

  private static Response post(String path, String body) {
    return given().basePath("").contentType("application/json").body(body).post(path);
  }

  /** Turns the lots of a product on. */
  static Response start(long product) {
    return post("/api/products/" + product + "/lot-tracking/start", "");
  }

  static Response stop(long product) {
    return post("/api/products/" + product + "/lot-tracking/stop", "");
  }

  static Response list(long variant) {
    return given().basePath("").get("/api/stock/" + variant + "/lots");
  }

  /** The lots with stock of a variant, as {@code "code expiresOn onHand"}. */
  static List<String> lots(long variant) {
    return list(variant)
        .then()
        .statusCode(200)
        .extract()
        .jsonPath()
        .getList(
            "items.collect { it.code + ' ' + it.expiresOn + ' ' + it.onHand }", String.class);
  }
}
