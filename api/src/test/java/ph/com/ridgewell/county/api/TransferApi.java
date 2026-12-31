package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** The requests of the transfer tests, as the signed-in caller, and what they left. */
final class TransferApi {
  private TransferApi() {}

  /** So much of what is on hand of a variant. */
  static String line(long variant, String quantity) {
    return "{\"variantId\":" + variant + ",\"quantity\":" + quantity + "}";
  }

  /** A transfer between two branches, each as JSON, under a key. */
  static String body(Object from, Object to, UUID key, String... lines) {
    return "{\"fromBranchId\":"
        + from
        + ",\"toBranchId\":"
        + to
        + ",\"lines\":["
        + String.join(",", lines)
        + "],\"idempotencyKey\":\""
        + key
        + "\"}";
  }

  /** A transfer of lots, and of what the lines say too. */
  static String withLots(String body, String... lotLines) {
    return "{\"lotLines\":[" + String.join(",", lotLines) + "]," + body.substring(1);
  }

  /** So much of a lot. */
  static String lotLine(long lot, String quantity) {
    return "{\"lotId\":" + lot + ",\"quantity\":" + quantity + "}";
  }

  /** The same of lots alone, with a key of its own. */
  static Response sendLots(Object from, Object to, String... lotLines) {
    return send(withLots(body(from, to, UUID.randomUUID()), lotLines));
  }

  static Response send(String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .post("/api/stock/transfers");
  }

  /** The same with a key of its own. */
  static Response send(Object from, Object to, String... lines) {
    return send(body(from, to, UUID.randomUUID(), lines));
  }

  /** A page of the transfers: the query with its {@code ?}, or nothing. */
  static Response page(String query) {
    return given().basePath("").get("/api/stock/transfers" + query);
  }

  /** What a transfer moved, in that order, as {@code "reason branch product lot change after"}. */
  static List<String> moved(Connection c, long transfer) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT m.reason || ' ' || b.name || ' ' || p.name || ' ' || coalesce(t.code, 'none')"
                + " || ' ' || trim_scale(m.change) || ' ' || trim_scale(m.on_hand_after) AS m"
                + " FROM stock_movement m JOIN branch b ON b.id = m.branch_id"
                + " JOIN product_variant v ON v.id = m.variant_id JOIN product p ON p.id ="
                + " v.product_id LEFT JOIN stock_lot t ON t.id = m.lot_id WHERE m.transfer_id = ?"
                + " ORDER BY m.id",
            transfer)
        .stream()
        .map(row -> (String) row.get("m"))
        .toList();
  }

  /** Everything a transfer could write in this business. */
  static List<Object> stored(Connection c, StockShop s) throws SQLException {
    List<Object> stored = new ArrayList<>(s.stored(c));
    stored.addAll(
        TestSql.rows(
            c, "SELECT * FROM stock_transfer WHERE tenant_id = ? ORDER BY id", s.tenant()));
    return stored;
  }
}
