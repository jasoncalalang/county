package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/** The requests of the payment tests, as the signed-in caller, and what they left. */
final class PaymentApi {
  private PaymentApi() {}

  /** So much of a payment for an order. */
  static String line(long order, String amount) {
    return "{\"orderId\":" + order + ",\"amount\":" + amount + "}";
  }

  /** A payment by GCash on the shop's day with a key of its own: each field, as JSON. */
  static Map<String, String> payment(String amount, String... lines) {
    Map<String, String> fields = new LinkedHashMap<>();
    fields.put("amount", amount);
    fields.put("method", "\"gcash\"");
    fields.put("reference", "\"GC-7781\"");
    fields.put("note", "\"Sent by her sister\"");
    fields.put("paidOn", "\"" + PaymentShop.TODAY + "\"");
    fields.put("idempotencyKey", "\"" + UUID.randomUUID() + "\"");
    fields.put("allocations", "[" + String.join(",", lines) + "]");
    return fields;
  }

  /** The same with this field sent as this JSON, or left out for null. */
  static Map<String, String> with(Map<String, String> payment, String field, String json) {
    Map<String, String> changed = new LinkedHashMap<>(payment);
    if (json == null) changed.remove(field);
    else changed.put(field, json);
    return changed;
  }

  static String body(Map<String, String> payment) {
    return payment.entrySet().stream()
        .map(field -> "\"" + field.getKey() + "\":" + field.getValue())
        .collect(Collectors.joining(",", "{", "}"));
  }

  static Response record(long reseller, Map<String, String> payment) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body(payment))
        .post("/api/resellers/" + reseller + "/payments");
  }

  /** A payment that is recorded; its id. */
  static long recorded(long reseller, String amount, String... lines) {
    return record(reseller, payment(amount, lines))
        .then()
        .statusCode(201)
        .extract()
        .jsonPath()
        .getLong("id");
  }

  /** A payment voided for this reason, as JSON. */
  static Response voided(long payment, String reason) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body("{\"reason\":" + reason + "}")
        .post("/api/payments/" + payment + "/void");
  }

  /** The credit of its reseller put on an order: the body as sent. */
  static Response credit(long order, String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .post("/api/orders/" + order + "/credit");
  }

  /** The body of a use of credit under this key. */
  static String creditKey(UUID key) {
    return "{\"idempotencyKey\":\"" + key + "\"}";
  }

  /** The credit of its reseller put on an order, under a key of its own. */
  static Response credit(long order) {
    return credit(order, creditKey(UUID.randomUUID()));
  }

  /** A page of a reseller's payments: the query with its {@code ?}, or nothing. */
  static Response page(long reseller, String query) {
    return given().basePath("").get("/api/resellers/" + reseller + "/payments" + query);
  }

  /** What a reseller owes and has left over, and for which orders. */
  static Response receivable(long reseller) {
    return given().basePath("").get("/api/resellers/" + reseller + "/receivable");
  }

  /** The owner confirms an order. */
  static Response confirm(long order) {
    return given().basePath("").post("/api/orders/" + order + "/confirm");
  }

  /** The operations of payments, as {@link AccessTable} has them. */
  static List<String> operations() {
    return AccessTable.LEVELS.keySet().stream()
        .filter(
            o ->
                o.matches(
                    "[A-Z]+ (payments(/.*)?|resellers/\\{id}/(payments|receivable)|orders/\\{id}/credit)"))
        .sorted()
        .toList();
  }

  /** The owner cancels an order. */
  static Response cancel(long order) {
    return given().basePath("").post("/api/orders/" + order + "/cancel");
  }

  /** The reseller cancels an order through their link. */
  static Response cancelByLink(String token, long order) {
    return given().basePath("").post("/api/order/" + token + "/orders/" + order + "/cancel");
  }

  /** The order is delivered, and not marked paid. */
  static Response deliver(long order) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body("{\"paid\":false}")
        .post("/api/orders/" + order + "/deliver");
  }

  /** The payments of a business with their lines and voids, as stored. */
  static List<Object> stored(Connection c, long tenant) throws SQLException {
    List<Object> stored = new ArrayList<>();
    for (String table : List.of("payment", "payment_allocation", "payment_void"))
      stored.addAll(
          TestSql.rows(
              c, "SELECT * FROM " + table + " WHERE tenant_id = ? ORDER BY 1", tenant));
    return stored;
  }
}
