package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The requests of the purchasing tests, as the signed-in caller. */
final class PurchaseApi {
  private PurchaseApi() {}

  /** A body with one field set to another value; null sends the field as null. */
  static Map<String, Object> with(Map<String, Object> body, String field, Object value) {
    var changed = new LinkedHashMap<>(body);
    changed.put(field, value);
    return changed;
  }

  static Map<String, Object> without(Map<String, Object> body, String field) {
    var changed = new LinkedHashMap<>(body);
    changed.remove(field);
    return changed;
  }

  /** A supplier with nothing but its name. */
  static Map<String, Object> supplier(String name) {
    return Map.of("name", name);
  }

  /** A supplier with every field, as a person may type them. */
  static Map<String, Object> acme() {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("name", " Acme Flour ");
    body.put("contactName", " Maria Santos ");
    body.put("mobile", "0917 555 0101");
    body.put("email", " Orders@Acme.example ");
    body.put("address", " 12 Mabini St, Pasig ");
    body.put("note", " Calls before noon ");
    return body;
  }

  private static Response send(String verb, String path, Object body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .request(verb, "/api/" + path);
  }

  static Response createSupplier(Map<String, Object> body) {
    return send("POST", "suppliers", body);
  }

  static Response saveSupplier(long id, Map<String, Object> body) {
    return send("PUT", "suppliers/" + id, body);
  }

  static Response suppliers() {
    return given().basePath("").get("/api/suppliers");
  }

  /** The id of a supplier made with nothing but its name. */
  static long supplierId(String name) {
    return createSupplier(supplier(name)).then().statusCode(201).extract().jsonPath().getLong("id");
  }

  /** A line of a purchase order: this many of the unit, of so much of the base unit, at this cost. */
  static Map<String, Object> line(
      long variant, long unit, int contains, String quantity, String cost) {
    Map<String, Object> line = new LinkedHashMap<>();
    line.put("variantId", variant);
    line.put("unitId", unit);
    line.put("contains", contains);
    line.put("quantity", new BigDecimal(quantity));
    line.put("cost", new BigDecimal(cost));
    return line;
  }

  /** A new purchase order of these lines, with a key of its own. */
  @SafeVarargs
  static Map<String, Object> order(long supplier, Map<String, Object>... lines) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("supplierId", supplier);
    body.put("lines", List.of(lines));
    body.put("idempotencyKey", UUID.randomUUID());
    return body;
  }

  static Response createOrder(Map<String, Object> body) {
    return send("POST", "purchase-orders", body);
  }

  /** The same with its body written out. */
  static Response createOrder(String body) {
    return send("POST", "purchase-orders", body);
  }

  static Response readOrder(long id) {
    return given().basePath("").get("/api/purchase-orders/" + id);
  }

  /** The id of a purchase order that was made as it was sent. */
  static long orderId(Map<String, Object> body) {
    return createOrder(body).then().statusCode(201).extract().jsonPath().getLong("id");
  }

  /** Orders the draft that a screen showed at this revision. */
  static Response placeOrder(long id, Object revision) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("revision", revision);
    return send("POST", "purchase-orders/" + id + "/order", body);
  }

  static Response closeOrder(long id) {
    return send("POST", "purchase-orders/" + id + "/close", Map.of());
  }

  /** The id of a purchase order that was made as it was sent and then ordered. */
  static long orderedId(Map<String, Object> body) {
    long id = orderId(body);
    placeOrder(id, 1).then().statusCode(200);
    return id;
  }

  static Response cancelOrder(long id) {
    return send("POST", "purchase-orders/" + id + "/cancel", Map.of());
  }

  /** The list of purchase orders with this query, such as {@code status=draft}. */
  static Response orders(String query) {
    return given().basePath("").get("/api/purchase-orders" + (query.isEmpty() ? "" : "?" + query));
  }

  static Response saveOrder(long id, Map<String, Object> body) {
    return send("PUT", "purchase-orders/" + id, body);
  }

  static Response lastLines(long supplier) {
    return given().basePath("").get("/api/suppliers/" + supplier + "/last-lines");
  }

  /** What is still to come, with this query, such as {@code limit=2}. */
  static Response receiving(String query) {
    return given().basePath("").get("/api/receiving" + (query.isEmpty() ? "" : "?" + query));
  }

  /** This much of a line came, in the base unit, where the screen showed that much came before. */
  static Map<String, Object> came(long line, String baseQuantity, String expectedReceived) {
    Map<String, Object> came = new LinkedHashMap<>();
    came.put("lineId", line);
    came.put("baseQuantity", new BigDecimal(baseQuantity));
    came.put("expectedReceived", new BigDecimal(expectedReceived));
    return came;
  }

  /** The same into the lot this names, a day as its text; null for a field that is not sent. */
  static Map<String, Object> inLot(Map<String, Object> came, String code, Object expiresOn) {
    var coded = code == null ? came : with(came, "lotCode", code);
    if (expiresOn == null) return coded;
    return with(
        coded, "expiresOn", expiresOn instanceof LocalDate day ? day.toString() : expiresOn);
  }

  /** A receipt of these lines, with a key of its own. */
  @SafeVarargs
  static Map<String, Object> receipt(Map<String, Object>... lines) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("reference", "DR 1042");
    body.put("lines", List.of(lines));
    body.put("idempotencyKey", UUID.randomUUID());
    return body;
  }

  static Response receive(long order, Map<String, Object> body) {
    return send("POST", "receiving/" + order + "/receipts", body);
  }

  /** What came and what is still to come of one purchase order. */
  static Response toReceive(long order) {
    return given().basePath("").get("/api/receiving/" + order);
  }
}
