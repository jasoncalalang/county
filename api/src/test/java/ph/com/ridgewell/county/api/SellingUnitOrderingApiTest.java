package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** An order's lines name what is ordered, not only the product (plan PI9, O1 to O6). */
@QuarkusTest
class SellingUnitOrderingApiTest {
  @Inject AgroalDataSource source;

  /** A line that names one of a product's selling units. */
  static String by(long sellingUnit, String quantity) {
    return "{\"sellingUnitId\":" + sellingUnit + ",\"quantity\":" + quantity + "}";
  }

  /** A line as sent before selling units, by the product alone. */
  static String of(long product, String quantity) {
    return "{\"productId\":" + product + ",\"quantity\":" + quantity + "}";
  }

  static Response place(String token, String... lines) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(
            "{\"lines\":["
                + String.join(",", lines)
                + "],\"idempotencyKey\":\""
                + UUID.randomUUID()
                + "\"}")
        .post("/api/order/" + token + "/orders");
  }

  static long placed(String token, String... lines) {
    return place(token, lines).then().statusCode(201).extract().jsonPath().getLong("id");
  }

  /** What an order's lines hold, as {@code "selling-unit unit contains base-quantity base legacy"}. */
  static List<String> stored(Connection c, long order) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT selling_unit_id || ' ' || unit_name || ' ' || contains || ' ' || base_quantity"
                + " || ' ' || base_unit_name || ' ' || unit AS l FROM order_line WHERE order_id = ?"
                + " ORDER BY id",
            order)
        .stream()
        .map(row -> (String) row.get("l"))
        .toList();
  }

  private CaseShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return CaseShop.make(c, subject);
    }
  }

  private static int i(long id) {
    return (int) id;
  }

  private static Response read(String token, long order) {
    return given().basePath("").get("/api/order/" + token + "/orders/" + order);
  }

  private long orders(CaseShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return (Long)
          TestSql.one(c, "SELECT count(*) AS n FROM sales_order WHERE tenant_id = ?", s.tenant())
              .get("n");
    }
  }

  // O1: stored by this release itself, with the trigger that fills an old release's lines off.
  @Test
  void anOrderHasALineForEachSellingUnitWithItsNameItsPriceAndWhatItContains()
      throws SQLException {
    CaseShop s = shop("selling-order");
    long order;
    try (Connection c = source.getConnection()) {
      SellingUnitFixtures.tierPrice(c, s.tenant(), s.crate(), s.gold(), "2200.55");
      SellingUnitFixtures.lineTriggers(c, "DISABLE");
      try {
        order =
            place(s.rosa(), by(s.kg(), "0.333"), by(s.crate(), "2"), by(s.pack(), "5"))
                .then()
                .statusCode(201)
                .body("lines.sellingUnitId", contains(i(s.pack()), i(s.crate()), i(s.kg())))
                .body("lines.productId", contains(i(s.ham()), i(s.ham()), i(s.rice())))
                .body("lines.unit", contains("pack", "Case", "kg"))
                .body("lines.fractional", contains(false, false, true))
                .body("lines.quantity", contains(5, 2, 0.333f))
                .body("lines.price", contains(120.0f, 2200.55f, 99.99f))
                .body("lines.total", contains(600.0f, 4401.1f, 33.3f))
                .body("total", is(5034.4f))
                .extract()
                .jsonPath()
                .getLong("id");
      } finally {
        SellingUnitFixtures.lineTriggers(c, "ENABLE");
      }
      assertEquals(
          List.of(
              s.pack() + " pack 1 5.000 pack pack",
              s.crate() + " Case 24 48.000 pack pc",
              s.kg() + " kg 1 0.333 kg kg"),
          stored(c, order));
    }
    read(s.rosa(), order)
        .then()
        .statusCode(200)
        .body("lines.sellingUnitId", contains(i(s.pack()), i(s.crate()), i(s.kg())));
  }

  // O2
  @Test
  void aLineThatNamesNoItemOrTwoOrOneAlreadyOnTheOrderIsRefusedOnTheLineAsSent()
      throws SQLException {
    CaseShop s = shop("selling-order-refused");
    String rice = by(s.kg(), "1");
    String none = "{\"quantity\":1}";
    String both =
        "{\"sellingUnitId\":" + s.crate() + ",\"productId\":" + s.ham() + ",\"quantity\":1}";
    Map<String, String> refused = new LinkedHashMap<>();
    refused.put(none, "Name one item");
    refused.put(both, "Name one item");
    refused.put(by(0, "1"), "must be greater than 0");
    refused.put(by(-1, "1"), "must be greater than 0");
    for (var line : refused.entrySet())
      place(s.ben(), rice, line.getKey())
          .then()
          .statusCode(422)
          .body("errors", is(Map.of("lines[1].sellingUnitId", line.getValue())));
    place(s.ben(), rice, "{\"sellingUnitId\":\"many\",\"quantity\":1}")
        .then()
        .statusCode(422)
        .body("errors.keySet()", contains("lines[1].sellingUnitId"));

    String crate = by(s.crate(), "1");
    String pack = by(s.pack(), "1");
    String ham = of(s.ham(), "1");
    for (var twice :
        List.of(List.of(crate, crate), List.of(pack, ham), List.of(ham, pack), List.of(ham, ham)))
      place(s.ben(), rice, twice.get(0), twice.get(1))
          .then()
          .statusCode(422)
          .body(
              "errors",
              is(Map.of("lines[2].sellingUnitId", "This item is already on another line")));

    place(s.ben(), rice, by(s.crate(), "0.5"))
        .then()
        .statusCode(422)
        .body(
            "errors",
            is(
                Map.of(
                    "lines[1].quantity",
                    "Hamonado is sold by the Case, so enter a whole number")));
    assertEquals(0, orders(s));
  }

  // O3: the form of a page rendered before the deploy.
  @Test
  void aLineThatNamesOnlyTheProductOrdersItsBaseUnitBesideABiggerOne() throws SQLException {
    CaseShop s = shop("selling-order-product");
    long order = placed(s.ben(), of(s.ham(), "5"), by(s.crate(), "2"));
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of(s.pack() + " pack 1 5.000 pack pack", s.crate() + " Case 24 48.000 pack pc"),
          stored(c, order));
    }
  }

  private void refusedOn(String token, String line, String field, String message) {
    place(token, line)
        .then()
        .statusCode(422)
        .body("errors", is(Map.of("lines[0]." + field, message)));
  }

  // O4
  @Test
  void whatIsNoLongerSoldIsRefusedAndWhatIsUnknownIsNotFound() throws SQLException {
    CaseShop s = shop("selling-order-gone");
    try (Connection c = source.getConnection()) {
      SellingUnitFixtures.retire(c, s.crate());
      SellingUnitFixtures.retire(c, s.kg());
      refusedOn(
          s.ben(),
          by(s.crate(), "1"),
          "sellingUnitId",
          "Hamonado by the Case is no longer available");
      // By the product alone, the field that line has.
      refusedOn(
          s.ben(), of(s.rice(), "1"), "productId", "Rice by the kg is no longer available");
      TestSql.execute(c, "UPDATE selling_unit SET active = true WHERE id = ?", s.crate());
      TestSql.execute(c, "UPDATE product SET active = false WHERE id = ?", s.ham());
      for (long sellingUnit : new long[] {s.pack(), s.crate()})
        refusedOn(
            s.ben(), by(sellingUnit, "1"), "sellingUnitId", "Hamonado is no longer available");
    }
    place(s.ben(), by(9_999_999, "1")).then().statusCode(404).body("detail", is("Not found"));
    place(s.ben(), of(9_999_999, "1")).then().statusCode(404).body("detail", is("Not found"));
    assertEquals(0, orders(s));
  }

  // O5
  @Test
  void aPlacedOrderKeepsItsLinesWhenTheSellingUnitIsRepricedAndRetired() throws SQLException {
    CaseShop s = shop("selling-order-kept");
    long order = placed(s.ben(), by(s.crate(), "2"));
    String before = read(s.ben(), order).asString();
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c, "UPDATE selling_unit SET price = 1, active = false WHERE id = ?", s.crate());
    }
    assertEquals(before, read(s.ben(), order).asString());
    read(s.ben(), order)
        .then()
        .body("lines.sellingUnitId", contains(i(s.crate())))
        .body("lines.price", contains(2400.0f))
        .body("total", is(4800.0f));
  }

  private String total(long order) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.one(c, "SELECT total FROM sales_order WHERE id = ?", order)
          .get("total")
          .toString();
    }
  }

  private void crateAt(CaseShop s, String price) throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c, "UPDATE selling_unit SET price = ?::numeric WHERE id = ?", price, s.crate());
    }
  }

  // O6
  @Test
  void aLineIsPricedByItsOwnSellingUnitUpToTheLargestLineThereIs() throws SQLException {
    CaseShop s = shop("selling-order-large");
    crateAt(s, "1000100.01");
    assertEquals("9999999999.99", total(placed(s.ben(), by(s.crate(), "9999"))));
    crateAt(s, "9999999999.99");
    assertEquals("9999999999.99", total(placed(s.ben(), by(s.crate(), "1"))));
    refusedOn(s.ben(), by(s.crate(), "9999"), "quantity", "Line total is too large");
  }
}
