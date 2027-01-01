package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;

/** The requests of an owner's PayMongo account, as the signed-in caller (plan PI17). */
final class OnlineApi {
  private OnlineApi() {}

  /** Where the connection is, as {@link AccessTable} writes a path. */
  static final String PATH = "settings/online-payments";

  /** A test key whose text ends in this letter repeated: built, so that none looks like a real one. */
  static String testKey(char letter) {
    return "sk_test_" + String.valueOf(letter).repeat(24);
  }

  /** The same, of the kind that moves money. */
  static String liveKey(char letter) {
    return "sk_live_" + String.valueOf(letter).repeat(24);
  }

  static String body(String key) {
    return "{\"secretKey\":\"" + key + "\"}";
  }

  static Response status() {
    return given().basePath("").get("/api/" + PATH);
  }

  static Response connect(String key) {
    return send(body(key));
  }

  static Response disconnect() {
    return given().basePath("").delete("/api/" + PATH);
  }

  static Response send(String body) {
    return given().basePath("").contentType("application/json").body(body).put("/api/" + PATH);
  }
}
