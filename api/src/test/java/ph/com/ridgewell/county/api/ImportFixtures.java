package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Import requests as JSON text, so a test can send any row, and the rows they leave behind. */
final class ImportFixtures {
  private ImportFixtures() {}

  /** The body of an import with this key and these rows, each a JSON value. */
  static String body(UUID key, String... rows) {
    return "{\"idempotencyKey\":\"" + key + "\",\"rows\":[" + String.join(",", rows) + "]}";
  }

  static String product(String name, String unit, String price) {
    return "{\"name\":\"" + name + "\",\"unit\":\"" + unit + "\",\"price\":" + price + "}";
  }

  static Response postProducts(String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .post("/api/imports/products");
  }

  /** A business's products in the order they were created. */
  static List<Map<String, Object>> products(Connection c, long tenant) throws SQLException {
    return TestSql.rows(
        c,
        "SELECT id, name, unit, price::text AS price, active, min_order_quantity::text AS minimum"
            + " FROM product WHERE tenant_id = ? ORDER BY id",
        tenant);
  }

  /** One column of rows read from the database. */
  static List<Object> column(List<Map<String, Object>> rows, String name) {
    return rows.stream().map(row -> row.get(name)).toList();
  }
}
