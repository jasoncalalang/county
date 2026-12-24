package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A product is sold by one of the business's units (plan PI9, P1 to P3, P5 and P6). */
@QuarkusTest
class ProductUnitApiTest {
  @Inject AgroalDataSource source;

  /** A business with a whole unit and a fractional one of its own, beside the three. */
  record Shop(long tenant, long tray, long gram, long pack, long kg) {}

  private Shop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, subject);
      return new Shop(
          tenant,
          UnitFixtures.unit(c, tenant, "Tray", false),
          UnitFixtures.unit(c, tenant, "g", true),
          UnitFixtures.seeded(c, tenant, "pack"),
          UnitFixtures.seeded(c, tenant, "kg"));
    }
  }

  /** A product body whose unit part is {@code unit}, as JSON members, or none. */
  static String body(String name, String unit, String minimum) {
    return "{\"name\":\""
        + name
        + "\","
        + (unit.isEmpty() ? "" : unit + ",")
        + "\"price\":120,\"minOrderQuantity\":"
        + minimum
        + "}";
  }

  static String by(long unit) {
    return "\"unitId\":" + unit;
  }

  static Response create(String body) {
    return given().basePath("").contentType("application/json").body(body).post("/api/products");
  }

  static Response save(long product, String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .put("/api/products/" + product);
  }

  static long created(String body) {
    return create(body).then().statusCode(201).extract().jsonPath().getLong("id");
  }

  /** A business's products as {@code "name legacy-code unit-id"}, in the order they were made. */
  private List<String> stored(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.rows(
              c,
              "SELECT name || ' ' || unit || ' ' || unit_id AS p FROM product WHERE tenant_id = ?"
                  + " ORDER BY id",
              tenant)
          .stream()
          .map(row -> (String) row.get("p"))
          .toList();
    }
  }

  private void sql(String statement, Object... args) throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, statement, args);
    }
  }

  // P1
  @Test
  @TestSecurity(
      user = "product-unit-own",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "product-unit-own")})
  void aProductIsMadeOnAUnitOfTheBusinessAndShowsItsNameIdAndFractions() throws SQLException {
    Shop s = shop("product-unit-own");
    long siomai =
        create(body("Siomai", by(s.tray()), "2"))
            .then()
            .statusCode(201)
            .body("unit", is("Tray"))
            .body("unitId", is((int) s.tray()))
            .body("fractional", is(false))
            .extract()
            .jsonPath()
            .getLong("id");
    create(body("Saffron", by(s.gram()), "0.5"))
        .then()
        .statusCode(201)
        .body("unit", is("g"))
        .body("unitId", is((int) s.gram()))
        .body("fractional", is(true));
    // The code the release before this one reads: whole or not.
    assertEquals(
        List.of("Siomai pc " + s.tray(), "Saffron kg " + s.gram()), stored(s.tenant()));
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items.unit", contains("Tray", "g"))
        .body("items.unitId", contains((int) s.tray(), (int) s.gram()))
        .body("items.fractional", contains(false, true));
    save(siomai, body("Siomai", by(s.gram()), "0.5"))
        .then()
        .statusCode(200)
        .body("unit", is("g"))
        .body("fractional", is(true));
    save(siomai, body("Siomai", by(s.pack()), "2")).then().statusCode(200).body("unit", is("pack"));
    assertEquals("Siomai pack " + s.pack(), stored(s.tenant()).getFirst());
  }

  // P1: the prices of a tier name each product's unit too.
  @Test
  @TestSecurity(
      user = "product-unit-tier",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "product-unit-tier")})
  void theTiersPriceListShowsTheUnitsName() throws SQLException {
    Shop s = shop("product-unit-tier");
    created(body("Siomai", by(s.tray()), "0"));
    int tier =
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"name\":\"Gold\"}")
            .post("/api/price-tiers")
            .then()
            .statusCode(201)
            .extract()
            .path("id");
    given()
        .basePath("")
        .get("/api/price-tiers/" + tier + "/prices")
        .then()
        .statusCode(200)
        .body("products.unit", contains("Tray"));
  }

  // P2
  @Test
  @TestSecurity(
      user = "product-unit-code",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "product-unit-code")})
  void aCodeStillPicksTheSeededUnitAlsoAfterItWasRenamed() throws SQLException {
    Shop s = shop("product-unit-code");
    create(body("Rice", "\"unit\":\"kg\"", "0.5"))
        .then()
        .statusCode(201)
        .body("unit", is("kg"))
        .body("unitId", is((int) s.kg()))
        .body("fractional", is(true));
    try (Connection c = source.getConnection()) {
      UnitFixtures.rename(c, s.kg(), "kilo");
    }
    create(body("Sugar", "\"unit\":\"kg\"", "0.5"))
        .then()
        .statusCode(201)
        .body("unit", is("kilo"))
        .body("unitId", is((int) s.kg()));
    assertEquals(List.of("Rice kg " + s.kg(), "Sugar kg " + s.kg()), stored(s.tenant()));
  }

  private static void refused(Response response, String field, String message) {
    response
        .then()
        .statusCode(422)
        .contentType("application/problem+json")
        .body("errors.keySet()", contains(field));
    if (message != null) response.then().body("errors.values()", contains(message));
  }

  // P3
  @Test
  @TestSecurity(
      user = "product-unit-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "product-unit-refused")})
  void aProductThatNamesNoOneUnitIsRefusedOnTheFieldAndNothingIsWritten() throws SQLException {
    Shop s = shop("product-unit-refused");
    long siomai = created(body("Siomai", by(s.tray()), "0"));
    var before = stored(s.tenant());
    String unit = "\"unit\":\"pack\"";
    for (String unitPart : List.of("", unit + "," + by(s.tray()), "\"unit\":null,\"unitId\":null")) {
      refused(create(body("Lihim", unitPart, "0")), "unitId", "Choose a unit");
      refused(save(siomai, body("Lihim", unitPart, "0")), "unitId", "Choose a unit");
    }
    for (String id : List.of("0", "-1", "\"tray\"")) {
      refused(create(body("Lihim", "\"unitId\":" + id, "0")), "unitId", null);
      refused(save(siomai, body("Lihim", "\"unitId\":" + id, "0")), "unitId", null);
    }
    refused(create(body("Lihim", "\"unit\":\"box\"", "0")), "unit", null);
    refused(save(siomai, body("Lihim", "\"unit\":\"box\"", "0")), "unit", null);
    // Unknown, so not found.
    create(body("Lihim", by(9_999_999), "0")).then().statusCode(404).body("detail", is("Not found"));
    save(siomai, body("Lihim", by(9_999_999), "0"))
        .then()
        .statusCode(404)
        .body("detail", is("Not found"));
    assertEquals(before, stored(s.tenant()));
  }

  // P3
  @Test
  @TestSecurity(
      user = "product-unit-retired",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "product-unit-retired")})
  void aRetiredUnitCannotBePickedAndAProductAlreadyOnItKeepsIt() throws SQLException {
    Shop s = shop("product-unit-retired");
    long siomai = created(body("Siomai", by(s.tray()), "0"));
    long rice = created(body("Rice", by(s.pack()), "0"));
    sql("UPDATE unit SET active = false WHERE id IN (?, ?)", s.tray(), s.kg());
    String message = "This unit is retired";
    refused(create(body("Lumpia", by(s.tray()), "0")), "unitId", message);
    refused(create(body("Lumpia", "\"unit\":\"kg\"", "0")), "unitId", message);
    refused(save(rice, body("Rice", by(s.tray()), "0")), "unitId", message);
    save(siomai, body("Siomai Special", by(s.tray()), "0"))
        .then()
        .statusCode(200)
        .body("name", is("Siomai Special"))
        .body("unit", is("Tray"));
    assertEquals(
        List.of("Siomai Special pc " + s.tray(), "Rice pack " + s.pack()), stored(s.tenant()));
  }

  // P3: pc and Tray have one legacy code, so only the id shows this change.
  @Test
  @TestSecurity(
      user = "product-unit-ordered",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "product-unit-ordered")})
  void theUnitOfAnOrderedProductDoesNotChangeAlsoBetweenTwoWholeUnits() throws SQLException {
    Shop s = shop("product-unit-ordered");
    long siomai = created(body("Siomai", by(s.tray()), "0"));
    long pc;
    try (Connection c = source.getConnection()) {
      pc = UnitFixtures.seeded(c, s.tenant(), "pc");
      long rosa = ReportFixtures.reseller(c, s.tenant(), "Rosa", "+639171234567");
      ReportFixtures.order(
          c,
          s.tenant(),
          rosa,
          1,
          "cancelled",
          LocalDate.parse("2026-12-24"),
          Instant.parse("2026-12-22T01:00:00Z"),
          false,
          "",
          new ReportFixtures.Line(siomai, "Siomai", "pc", "2", "120"));
    }
    for (long unit : List.of(pc, s.gram()))
      save(siomai, body("Siomai", by(unit), "0"))
          .then()
          .statusCode(409)
          .body("detail", is("Unit cannot change after ordering"));
    save(siomai, body("Siomai Special", by(s.tray()), "0")).then().statusCode(200);
    assertEquals(List.of("Siomai Special pc " + s.tray()), stored(s.tenant()));
  }

  // P5
  @Test
  @TestSecurity(
      user = "product-unit-minimum",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "product-unit-minimum")})
  void aMinimumFollowsWhetherTheUnitTakesFractionsAndItsRefusalNamesTheUnit()
      throws SQLException {
    Shop s = shop("product-unit-minimum");
    String message = "Use a whole number: this product is sold by the Tray";
    refused(create(body("Siomai", by(s.tray()), "0.5")), "minOrderQuantity", message);
    long saffron = created(body("Saffron", by(s.gram()), "0.5"));
    // The stored minimum is judged by the new unit.
    refused(
        save(saffron, "{\"name\":\"Saffron\",\"price\":120," + by(s.tray()) + "}"),
        "minOrderQuantity",
        message);
    save(saffron, body("Saffron", by(s.tray()), "3")).then().statusCode(200);
  }
}
