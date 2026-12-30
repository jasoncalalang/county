package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;
import java.util.LinkedHashMap;
import java.util.Map;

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
}
