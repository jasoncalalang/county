package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;

import io.restassured.response.Response;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import ph.com.ridgewell.county.api.RecipeShop.Part;

/** The requests of the production run tests, as the signed-in caller, and what they left. */
final class ProductionApi {
  private ProductionApi() {}

  /** So much of a variant was made under a key, and so much of each of these went in. */
  static String made(long variant, String produced, UUID key, Part... used) {
    return "{\"variantId\":"
        + variant
        + ",\"produced\":"
        + produced
        + ",\"lines\":"
        + Arrays.stream(used)
            .map(
                part ->
                    "{\"ingredientVariantId\":"
                        + part.ingredient()
                        + ",\"used\":"
                        + part.quantity()
                        + "}")
            .collect(Collectors.joining(",", "[", "]"))
        + ",\"idempotencyKey\":\""
        + key
        + "\"}";
  }

  /** The same with a key of its own. */
  static String made(long variant, String produced, Part... used) {
    return made(variant, produced, UUID.randomUUID(), used);
  }

  /** The same run with this field said too, as JSON. */
  static String and(String body, String field, String value) {
    return "{\"" + field + "\":" + value + "," + body.substring(1);
  }

  /** The same run made for the orders of a day. */
  static String madeFor(LocalDate day, String body) {
    return and(body, "forDate", "\"" + day + "\"");
  }

  static Response record(String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .post("/api/production-runs");
  }

  /** A page of what was made, with this query. */
  static Response page(String query) {
    return given().basePath("").get("/api/production-runs" + query);
  }

  static Response run(long id) {
    return given().basePath("").get("/api/production-runs/" + id);
  }

  /** What a run moved, in that order, as {@code "reason product lot change"}. */
  static List<String> moved(Connection c, long run) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT m.reason || ' ' || p.name || ' ' || coalesce(t.code, 'none') || ' ' ||"
                + " trim_scale(m.change) AS m FROM stock_movement m JOIN product_variant v ON v.id"
                + " = m.variant_id JOIN product p ON p.id = v.product_id LEFT JOIN stock_lot t ON"
                + " t.id = m.lot_id WHERE m.production_run_id = ? ORDER BY m.id",
            run)
        .stream()
        .map(row -> (String) row.get("m"))
        .toList();
  }

  /** The lines a run has, by ingredient, as {@code "product planned used"}. */
  static List<String> lines(Connection c, long run) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT product_name || ' ' || trim_scale(planned) || ' ' || trim_scale(used) AS l FROM"
                + " production_run_line WHERE run_id = ? ORDER BY ingredient_variant_id",
            run)
        .stream()
        .map(row -> (String) row.get("l"))
        .toList();
  }

  /** How many runs the business has. */
  static long runs(Connection c, long tenant) throws SQLException {
    return ((Number)
            TestSql.one(c, "SELECT count(*) AS n FROM production_run WHERE tenant_id = ?", tenant)
                .get("n"))
        .longValue();
  }

  /** Everything a run could write in this business. */
  static List<Object> stored(Connection c, StockShop s) throws SQLException {
    List<Object> stored = s.stored(c);
    for (String table : List.of("production_run", "production_run_line"))
      stored.addAll(
          TestSql.rows(
              c, "SELECT * FROM " + table + " WHERE tenant_id = ? ORDER BY id", s.tenant()));
    return stored;
  }
}
