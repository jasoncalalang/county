package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;

/** The requests of a business's texts, as the signed-in caller (plan PI19, C). */
final class SmsApi {
  private SmsApi() {}

  /** Where the connection is, as {@link AccessTable} writes a path. */
  static final String PATH = "settings/sms";

  /** Where the texts are listed. */
  static final String MESSAGES = "sms-messages";

  static String body(String key) {
    return "{\"apiKey\":\"" + key + "\"}";
  }

  static String body(String key, String senderName) {
    return "{\"apiKey\":\"" + key + "\",\"senderName\":\"" + senderName + "\"}";
  }

  static Response status() {
    return given().basePath("").get("/api/" + PATH);
  }

  /** The texts of the business, with this query. */
  static Response list(String query) {
    return given().basePath("").get("/api/" + MESSAGES + query);
  }

  static Response connect(String key) {
    return send(body(key));
  }

  static Response connect(String key, String senderName) {
    return send(body(key, senderName));
  }

  static Response disconnect() {
    return given().basePath("").delete("/api/" + PATH);
  }

  /** Turns the texts of a reseller on. */
  static Response start(long reseller) {
    return given().basePath("").post("/api/resellers/" + reseller + "/sms/start");
  }

  /** Turns them off. */
  static Response stop(long reseller) {
    return given().basePath("").post("/api/resellers/" + reseller + "/sms/stop");
  }

  static Response send(String body) {
    return given().basePath("").contentType("application/json").body(body).put("/api/" + PATH);
  }
}
