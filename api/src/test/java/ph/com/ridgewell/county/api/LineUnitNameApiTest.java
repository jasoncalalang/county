package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.DiscrepancyFixtures.fileAsOwner;
import static ph.com.ridgewell.county.api.DiscrepancyFixtures.readAsOwner;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import io.restassured.response.ValidatableResponse;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A line keeps its unit's name and whether it took fractions (plan PI9, L1, L2 and L4). */
@QuarkusTest
class LineUnitNameApiTest {
  @Inject AgroalDataSource source;

  /** A shop whose ham is sold by the Tray, a whole unit of its own, and whose rice by the g. */
  record Shop(DiscrepancyFixtures.Shop base, long tray) {
    String token() {
      return base.rosaToken();
    }
  }

  private Shop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var base = DiscrepancyFixtures.shop(c, subject);
      long tray = UnitFixtures.unit(c, base.tenant(), "Tray", false);
      UnitFixtures.put(c, base.ham(), tray);
      UnitFixtures.put(c, base.rice(), UnitFixtures.unit(c, base.tenant(), "g", true));
      return new Shop(base, tray);
    }
  }

  private static String line(long product, String quantity) {
    return "{\"productId\":" + product + ",\"quantity\":" + quantity + "}";
  }

  private static String lines(Shop s) {
    return "\"lines\":[" + line(s.base().ham(), "2") + "," + line(s.base().rice(), "0.5") + "]";
  }

  private static Response post(String path, String body) {
    return given().basePath("").contentType("application/json").body(body).post(path);
  }

  private static String key() {
    return "\"idempotencyKey\":\"" + UUID.randomUUID() + "\"";
  }

  private static ValidatableResponse placed(Shop s) {
    return post("/api/order/" + s.token() + "/orders", "{" + lines(s) + "," + key() + "}")
        .then()
        .statusCode(201);
  }

  private static ValidatableResponse quoted(Shop s) {
    return post(
            "/api/quotes",
            "{\"resellerId\":"
                + s.base().rosa()
                + ","
                + lines(s)
                + ",\"note\":\"\",\"expiresOn\":\"2099-01-01\"}")
        .then()
        .statusCode(201);
  }

  private static ValidatableResponse accepted(Shop s, long quote) {
    return post("/api/order/" + s.token() + "/quotes/" + quote + "/accept", "{" + key() + "}")
        .then()
        .statusCode(201);
  }

  private static long id(ValidatableResponse response) {
    return response.extract().jsonPath().getLong("id");
  }

  /** The two lines of a view: ham by {@code whole}, and rice by the g. */
  private static void shows(ValidatableResponse view, String whole) {
    view.body("lines.unit", contains(whole, "g")).body("lines.fractional", contains(false, true));
  }

  private static ValidatableResponse get(String path) {
    return given().basePath("").get(path).then().statusCode(200);
  }

  private static void post(String path) {
    given().basePath("").contentType("application/json").post(path).then().statusCode(200);
  }

  /** Confirms and delivers the order, then reports both lines short as the owner. */
  private static ValidatableResponse reported(Shop s, long order) {
    post("/api/orders/" + order + "/confirm");
    post("/api/orders/" + order + "/deliver", "{\"paid\":true}").then().statusCode(200);
    return fileAsOwner(
            order,
            DiscrepancyFixtures.body(
                DiscrepancyFixtures.line(s.base().ham(), "1"),
                DiscrepancyFixtures.line(s.base().rice(), "0.25")))
        .then()
        .statusCode(201);
  }

  private List<String> stored(String table, String parent, long id) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.rows(
              c,
              "SELECT unit_name || ' ' || fractional || ' ' || unit AS u FROM "
                  + table
                  + " WHERE "
                  + parent
                  + " = ? ORDER BY id",
              id)
          .stream()
          .map(row -> (String) row.get("u"))
          .toList();
    }
  }

  // L1
  @Test
  @TestSecurity(
      user = "line-unit-shown",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "line-unit-shown")})
  void everyLineAndThePriceListCarryTheUnitsNameAndWhetherItTakesFractions() throws SQLException {
    Shop s = shop("line-unit-shown");
    get("/api/order/" + s.token())
        .body("products.find { it.name == 'Hamonado' }.unit", is("Tray"))
        .body("products.find { it.name == 'Hamonado' }.fractional", is(false))
        .body("products.find { it.name == 'Rice' }.unit", is("g"))
        .body("products.find { it.name == 'Rice' }.fractional", is(true));
    var placed = placed(s);
    shows(placed, "Tray");
    long order = id(placed);
    shows(get("/api/orders/" + order), "Tray");
    shows(get("/api/order/" + s.token() + "/orders/" + order), "Tray");
    get("/api/orders").body("items[0].items.unit", contains("Tray", "g"));
    var quoted = quoted(s);
    shows(quoted, "Tray");
    long quote = id(quoted);
    post("/api/quotes/" + quote + "/send");
    shows(get("/api/order/" + s.token() + "/quotes/" + quote), "Tray");
    shows(accepted(s, quote), "Tray");
    shows(reported(s, order), "Tray");
    shows(readAsOwner(order).then().statusCode(200), "Tray");
  }

  private static final List<String> LINE_TABLES =
      List.of("order_line", "quote_line", "discrepancy_line");

  private void theTriggers(String state) throws SQLException {
    try (Connection c = source.getConnection()) {
      for (String table : LINE_TABLES)
        TestSql.execute(c, "ALTER TABLE " + table + " " + state + " TRIGGER line_fill_unit");
    }
  }

  // L1: written by this release itself, and the old column still gets a code it allows.
  @Test
  @TestSecurity(
      user = "line-unit-stored",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "line-unit-stored")})
  void everyLineIsStoredWithTheNameAndTheFractionsWithNoHelpFromTheOldReleasesTrigger()
      throws SQLException {
    Shop s = shop("line-unit-stored");
    long order;
    long quote;
    long accepted;
    long report;
    theTriggers("DISABLE");
    try {
      order = id(placed(s));
      quote = id(quoted(s));
      post("/api/quotes/" + quote + "/send");
      accepted = id(accepted(s, quote));
      report = id(reported(s, order));
    } finally {
      theTriggers("ENABLE");
    }
    var expected = List.of("Tray false pc", "g true kg");
    assertEquals(expected, stored("order_line", "order_id", order));
    assertEquals(expected, stored("quote_line", "quote_id", quote));
    assertEquals(expected, stored("order_line", "order_id", accepted));
    assertEquals(expected, stored("discrepancy_line", "report_id", report));
  }

  // L2
  @Test
  @TestSecurity(
      user = "line-unit-renamed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "line-unit-renamed")})
  void aRenamedAndRetiredUnitChangesNoLineAlreadyWrittenOnlyNewOnes() throws SQLException {
    Shop s = shop("line-unit-renamed");
    long order = id(placed(s));
    reported(s, order);
    long quote = id(quoted(s));
    post("/api/quotes/" + quote + "/send");
    UnitApiTest.save(s.tray(), UnitApiTest.edit("Crate", true)).then().statusCode(200);
    UnitApiTest.save(s.tray(), UnitApiTest.edit("Crate", false)).then().statusCode(200);

    shows(get("/api/orders/" + order), "Tray");
    get("/api/orders").body("items[0].items.unit", contains("Tray", "g"));
    shows(readAsOwner(order).then().statusCode(200), "Tray");
    shows(get("/api/quotes/" + quote), "Tray");
    long accepted = id(accepted(s, quote));
    shows(get("/api/orders/" + accepted), "Tray");
    // The product keeps working under the retired unit, by its name of today.
    get("/api/order/" + s.token())
        .body("products.find { it.name == 'Hamonado' }.unit", is("Crate"));
    shows(placed(s), "Crate");
  }

  // L4: rows of the kind the migration leaves, where the line and its product had parted already.
  @Test
  @TestSecurity(
      user = "line-unit-parted",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "line-unit-parted")})
  void aLineInKgOfAProductNowSoldByThePackStaysInKg() throws SQLException {
    long order;
    long quote;
    DiscrepancyFixtures.Shop s;
    try (Connection c = source.getConnection()) {
      s = DiscrepancyFixtures.shop(c, "line-unit-parted");
      order =
          DiscrepancyFixtures.order(
                  c,
                  s,
                  s.rosa(),
                  "placed",
                  new DiscrepancyFixtures.Line(s.ham(), "Hamonado", "kg", "0.5", "120.00"))
              .id();
      quote =
          TestSql.id(
              TestSql.one(
                  c,
                  "INSERT INTO quote(tenant_id,reseller_id,number,created_at,expires_on,"
                      + "delivery_date,total,status,sent_at) VALUES (?,?,1,now(),'2099-01-01',"
                      + "'2099-01-01',60,'sent',now()) RETURNING id",
                  s.tenant(),
                  s.rosa()));
      TestSql.execute(
          c,
          "INSERT INTO quote_line(tenant_id,quote_id,product_id,product_name,unit,quantity,price,"
              + "total) VALUES (?,?,?,'Hamonado','kg',0.5,120,60)",
          s.tenant(),
          quote,
          s.ham());
      TestSql.execute(
          c, "UPDATE business SET next_order_number = 2, next_quote_number = 2 WHERE id = ?", s.tenant());
    }
    get("/api/orders/" + order)
        .body("lines.unit", contains("kg"))
        .body("lines.fractional", contains(true));
    accepted(new Shop(s, 0), quote)
        .body("lines.unit", contains("kg"))
        .body("lines.fractional", contains(true))
        .body("lines.quantity", contains(0.5f));
  }
}
