package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.DiscrepancyFixtures.body;
import static ph.com.ridgewell.county.api.DiscrepancyFixtures.fileAsReseller;
import static ph.com.ridgewell.county.api.DiscrepancyFixtures.line;
import static ph.com.ridgewell.county.api.DiscrepancyFixtures.readAsReseller;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** A report's lines name what was short of the order's own lines (plan PI9, DR1 and DR2). */
@QuarkusTest
class SellingUnitDiscrepancyApiTest {
  @Inject AgroalDataSource source;

  /** What was received of one of a product's selling units. */
  static String by(long sellingUnit, String received) {
    return "{\"sellingUnitId\":" + sellingUnit + ",\"receivedQuantity\":" + received + "}";
  }

  private CaseShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return CaseShop.make(c, subject);
    }
  }

  /** An order of Ben's with these lines, delivered. */
  private long delivered(CaseShop s, String... lines) throws SQLException {
    long order = SellingUnitOrderingApiTest.placed(s.ben(), lines);
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c, "UPDATE sales_order SET status = 'delivered', delivered_at = now() WHERE id = ?", order);
    }
    return order;
  }

  /** 2 Case and 5 packs of the one product. */
  private long both(CaseShop s) throws SQLException {
    return delivered(
        s,
        SellingUnitOrderingApiTest.by(s.crate(), "2"),
        SellingUnitOrderingApiTest.by(s.pack(), "5"));
  }

  private static int i(long id) {
    return (int) id;
  }

  private List<String> stored(Connection c, long report) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT selling_unit_id || ' ' || unit_name || ' ' || contains || ' ' || unit AS l FROM"
                + " discrepancy_line WHERE report_id = ? ORDER BY id",
            report)
        .stream()
        .map(row -> (String) row.get("l"))
        .toList();
  }

  // DR1: with the trigger that fills an old release's lines off.
  @Test
  void aReportNamesTheOrdersLinesBySellingUnitAndIsShortByThatUnitsPrice() throws SQLException {
    CaseShop s = shop("selling-report");
    long order = both(s);
    try (Connection c = source.getConnection()) {
      SellingUnitFixtures.lineTriggers(c, "DISABLE");
      try {
        long report =
            fileAsReseller(s.ben(), order, body(by(s.crate(), "1"), by(s.pack(), "3")))
                .then()
                .statusCode(201)
                .body("lines.sellingUnitId", contains(i(s.crate()), i(s.pack())))
                .body("lines.productId", contains(i(s.ham()), i(s.ham())))
                .body("lines.unit", contains("Case", "pack"))
                .body("lines.orderedQuantity", contains(2, 5))
                .body("lines.receivedQuantity", contains(1, 3))
                .body("lines.price", contains(2400.0f, 120.0f))
                .body("lines.shortfallTotal", contains(2400.0f, 240.0f))
                .body("shortfallTotal", is(2640.0f))
                .extract()
                .jsonPath()
                .getLong("id");
        assertEquals(
            List.of(s.crate() + " Case 24 pc", s.pack() + " pack 1 pack"), stored(c, report));
      } finally {
        SellingUnitFixtures.lineTriggers(c, "ENABLE");
      }
    }
    readAsReseller(s.ben(), order)
        .then()
        .statusCode(200)
        .body("lines.sellingUnitId", contains(i(s.crate()), i(s.pack())));
  }

  private static String ofProduct(long product, String received) {
    return "{\"productId\":" + product + ",\"receivedQuantity\":" + received + "}";
  }

  // DR1: the form of a page rendered before the deploy.
  @Test
  void aLineThatNamesOnlyTheProductMeansTheOrdersLineByItsBaseUnit() throws SQLException {
    CaseShop s = shop("selling-report-product");
    fileAsReseller(s.ben(), both(s), body(ofProduct(s.ham(), "4")))
        .then()
        .statusCode(201)
        .body("lines.sellingUnitId", contains(i(s.pack())))
        .body("shortfallTotal", is(120.0f));
    long crates = delivered(s, SellingUnitOrderingApiTest.by(s.crate(), "2"));
    refused(
        fileAsReseller(s.ben(), crates, body(ofProduct(s.ham(), "1"))),
        "lines[0].productId",
        "This item is not on the order");
  }

  private static void refused(Response response, String field, String message) {
    response.then().statusCode(422).body("errors", is(Map.of(field, message)));
  }

  // DR2
  @Test
  void aLineThatNamesNoItemOrTwoOrOneNotOnTheOrderIsRefusedOnTheLineAsSent()
      throws SQLException {
    CaseShop s = shop("selling-report-refused");
    long order = both(s);
    String key = "lines[1].sellingUnitId";
    String pack = by(s.pack(), "4");
    Map<String, String> refused = new LinkedHashMap<>();
    refused.put("{\"receivedQuantity\":1}", "Name one item");
    refused.put(
        "{\"sellingUnitId\":" + s.crate() + ",\"productId\":" + s.ham() + ",\"receivedQuantity\":1}",
        "Name one item");
    refused.put(by(0, "1"), "must be greater than 0");
    refused.put(by(-1, "1"), "must be greater than 0");
    refused.put(by(s.kg(), "1"), "This item is not on the order");
    refused.put(by(9_999_999, "1"), "This item is not on the order");
    refused.put(pack, "This item is already on another line");
    refused.put(ofProduct(s.ham(), "4"), "This item is already on another line");
    for (var each : refused.entrySet())
      refused(fileAsReseller(s.ben(), order, body(pack, each.getKey())), key, each.getValue());
    fileAsReseller(
            s.ben(), order, body(pack, "{\"sellingUnitId\":\"many\",\"receivedQuantity\":1}"))
        .then()
        .statusCode(422)
        .body("errors.keySet()", contains(key));
    refused(
        fileAsReseller(s.ben(), order, body(pack, by(s.crate(), "0.5"))),
        "lines[1].receivedQuantity",
        "Hamonado is sold by the Case, so enter a whole number");
    readAsReseller(s.ben(), order).then().statusCode(404);
  }
}
