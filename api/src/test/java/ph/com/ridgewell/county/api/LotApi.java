package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;
import java.util.List;
import java.util.UUID;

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

  private static String text(String name, String value) {
    return value == null ? "" : ",\"" + name + "\":\"" + value + "\"";
  }

  /** Goods in, under a key: the code, the date and the note are null for none. */
  static String receipt(
      String reason, String quantity, String code, String expiresOn, String note, UUID key) {
    return "{\"reason\":\""
        + reason
        + "\",\"quantity\":"
        + quantity
        + text("code", code)
        + text("expiresOn", expiresOn)
        + text("note", note)
        + text("idempotencyKey", key.toString())
        + "}";
  }

  static Response receive(long variant, String body) {
    return post("/api/stock/" + variant + "/lots", StockApi.shown(body));
  }

  /** The same with no note and a key of its own. */
  static Response receive(
      long variant, String reason, String quantity, String code, String expiresOn) {
    return receive(variant, receipt(reason, quantity, code, expiresOn, null, UUID.randomUUID()));
  }

  /** Goods on hand put into a lot, under a key: the code, the date and the note are null for none. */
  static String sorting(String quantity, String code, String expiresOn, String note, UUID key) {
    return "{\"quantity\":"
        + quantity
        + text("code", code)
        + text("expiresOn", expiresOn)
        + text("note", note)
        + text("idempotencyKey", key.toString())
        + "}";
  }

  /** Puts goods that are in no lot into one. */
  static Response sort(long variant, String body) {
    return post("/api/stock/" + variant + "/sorts", StockApi.shown(body));
  }

  /** The same with no note and a key of its own. */
  static Response sort(long variant, String quantity, String code, String expiresOn) {
    return sort(variant, sorting(quantity, code, expiresOn, null, UUID.randomUUID()));
  }

  /** Writes goods off from a lot: the body is an adjustment's. */
  static Response remove(long lot, String body) {
    return post("/api/lots/" + lot + "/removals", body);
  }

  /** The same with no note and a key of its own. */
  static Response remove(long lot, String reason, String quantity) {
    return remove(lot, StockApi.adjustment(reason, quantity, null, UUID.randomUUID()));
  }

  /** Counts a lot: the body is a count's, with what was shown as in the lot. */
  static Response count(long lot, String body) {
    return post("/api/lots/" + lot + "/counts", body);
  }

  /** The same with no note and a key of its own. */
  static Response count(long lot, String counted, String expectedOnHand) {
    return count(lot, StockApi.counted(counted, expectedOnHand, null, UUID.randomUUID()));
  }

  /** What expires within these days, or with {@code ""} within the days nobody chose. */
  static Response expiring(String days) {
    return given()
        .basePath("")
        .get("/api/lots/expiring" + (days.isEmpty() ? "" : "?days=" + days));
  }

  /** What names a lot, the code and the date null for none. */
  static String identity(String code, String expiresOn) {
    return ("{" + text("code", code) + text("expiresOn", expiresOn) + "}").replace("{,", "{");
  }

  static Response correct(long lot, String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .put("/api/lots/" + lot);
  }

  static Response correct(long lot, String code, String expiresOn) {
    return correct(lot, identity(code, expiresOn));
  }

  static Response lot(long lot) {
    return given().basePath("").get("/api/lots/" + lot);
  }

  static Response movements(long lot, String query) {
    return given().basePath("").get("/api/lots/" + lot + "/movements" + query);
  }

  static Response ofOrder(long order) {
    return given().basePath("").get("/api/orders/" + order + "/lots");
  }

  static Response list(long variant) {
    return list(variant, "");
  }

  static Response list(long variant, String query) {
    return given().basePath("").get("/api/stock/" + variant + "/lots" + query);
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
