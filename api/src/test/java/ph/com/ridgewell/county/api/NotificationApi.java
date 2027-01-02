package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;
import java.util.List;
import java.util.UUID;

/** What members ask of notifications, and what a reseller sends that makes one (plan PI19). */
final class NotificationApi {
  private NotificationApi() {}

  private static Response post(String token, String path, String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .post("/api/order/" + token + "/" + path);
  }

  /** The operations of notifications, which every member may call (plan PI19, 3.3). */
  static List<String> operations() {
    return AccessTable.LEVELS.keySet().stream()
        .filter(operation -> operation.matches("[A-Z]+ notifications(/.*)?"))
        .sorted()
        .toList();
  }

  /** What the signed-in member is told of, with this query. */
  static Response list(String query) {
    return given().basePath("").get("/api/notifications" + query);
  }

  /** How much of it the signed-in member has not read. */
  static Response count() {
    return given().basePath("").get("/api/notifications/count");
  }

  /** The signed-in member has read everything up to this id. */
  static Response read(Object upTo) {
    return send("{\"upTo\":" + upTo + "}");
  }

  /** The same with this body. */
  static Response send(String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .post("/api/notifications/read");
  }

  /** What the signed-in member gets by email. */
  static Response settings() {
    return given().basePath("").get("/api/notifications/settings");
  }

  /** The signed-in member wants email or not. */
  static Response email(Object wanted) {
    return sendSettings("{\"email\":" + wanted + "}");
  }

  /** The same with this body. */
  static Response sendSettings(String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .put("/api/notifications/settings");
  }

  /** Places an order of so many of a product under this key. */
  static Response place(String token, long product, String quantity, UUID key) {
    return place(token, product, quantity, key, "");
  }

  /** The same with this note, as JSON writes it. */
  static Response place(String token, long product, String quantity, UUID key, String note) {
    return post(
        token,
        "orders",
        "{\"lines\":[{"
            + CatalogFixtures.baseOf(product)
            + ",\"quantity\":"
            + quantity
            + "}],\"note\":\""
            + note
            + "\",\"idempotencyKey\":\""
            + key
            + "\"}");
  }

  /** The id of an order of one of a product, placed now. */
  static long placed(String token, long product) {
    return place(token, product, "1", UUID.randomUUID())
        .then()
        .statusCode(201)
        .extract()
        .jsonPath()
        .getLong("id");
  }

  static Response cancel(String token, long order) {
    return post(token, "orders/" + order + "/cancel", "{}");
  }

  static Response accept(String token, long quote, UUID key) {
    return post(token, "quotes/" + quote + "/accept", "{\"idempotencyKey\":\"" + key + "\"}");
  }

  static Response decline(String token, long quote) {
    return post(token, "quotes/" + quote + "/decline", "{}");
  }
}
