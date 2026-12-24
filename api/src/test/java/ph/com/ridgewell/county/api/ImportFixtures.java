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

  static String product(String name, long unit, String price) {
    return "{\"name\":\"" + name + "\",\"unitId\":" + unit + ",\"price\":" + price + "}";
  }

  static Response postProducts(String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .post("/api/imports/products");
  }

  /** A business's products, with the unit and the price of each one's base selling unit. */
  static List<Map<String, Object>> products(Connection c, long tenant) throws SQLException {
    return TestSql.rows(
        c,
        "SELECT p.id, p.name, u.name AS unit, s.price::text AS price, p.active,"
            + " p.min_order_quantity::text AS minimum FROM product p JOIN product_variant v ON"
            + " v.product_id = p.id JOIN selling_unit s ON s.variant_id = v.id AND s.contains = 1"
            + " JOIN unit u ON u.id = s.unit_id WHERE p.tenant_id = ? ORDER BY p.id",
        tenant);
  }

  /** One column of rows read from the database. */
  static List<Object> column(List<Map<String, Object>> rows, String name) {
    return rows.stream().map(row -> row.get(name)).toList();
  }

  /** A business's finished imports, oldest first. */
  static List<Map<String, Object>> batches(Connection c, long tenant) throws SQLException {
    return TestSql.rows(
        c,
        "SELECT kind, idempotency_key, created_count, created_by_user_id, created_at"
            + " FROM import_batch WHERE tenant_id = ? ORDER BY id",
        tenant);
  }

  /** A finished import as stored, by the business's owner. */
  static void batch(Connection c, long tenant, String kind, UUID key, int count)
      throws SQLException {
    TestSql.execute(
        c,
        "INSERT INTO import_batch(tenant_id,kind,idempotency_key,created_count,"
            + "created_by_user_id,created_at) SELECT id, ?, ?, ?, owner_user_id, now()"
            + " FROM business WHERE id = ?",
        kind,
        key,
        count,
        tenant);
  }

  static String reseller(String name, String mobile) {
    return "{\"name\":\"" + name + "\",\"mobile\":\"" + mobile + "\"}";
  }

  static Response postResellers(String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .post("/api/imports/resellers");
  }

  /** A business's resellers in the order they were created. */
  static List<Map<String, Object>> resellers(Connection c, long tenant) throws SQLException {
    return TestSql.rows(
        c,
        "SELECT id, name, mobile, token, token_expires_at, status, price_tier_id,"
            + " delivery_days::text AS days FROM reseller WHERE tenant_id = ? ORDER BY id",
        tenant);
  }
}
