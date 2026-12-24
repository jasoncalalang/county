package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.body;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.by;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.create;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.created;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.save;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The units a product is sold by, its base unit first (plan PI9, U1 to U9). */
@QuarkusTest
class SellingUnitApiTest {
  @Inject AgroalDataSource source;

  /** A business with a whole unit and a fractional one of its own, beside the three. */
  record Shop(long tenant, long crate, long sack, long pack, long kg, long pc) {}

  private Shop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, subject);
      return new Shop(
          tenant,
          UnitFixtures.unit(c, tenant, "Case", false),
          UnitFixtures.unit(c, tenant, "Sack", true),
          UnitFixtures.seeded(c, tenant, "pack"),
          UnitFixtures.seeded(c, tenant, "kg"),
          UnitFixtures.seeded(c, tenant, "pc"));
    }
  }

  /** The units a product is stored with, as {@code "name contains price active"}. */
  private List<String> stored(long product) throws SQLException {
    try (Connection c = source.getConnection()) {
      return SellingUnitFixtures.of(c, product);
    }
  }

  /** The price the release before selling units reads. */
  private BigDecimal legacyPrice(long product) throws SQLException {
    try (Connection c = source.getConnection()) {
      return (BigDecimal)
          TestSql.one(c, "SELECT price FROM product WHERE id = ?", product).get("price");
    }
  }

  private long base(long product) throws SQLException {
    try (Connection c = source.getConnection()) {
      return SellingUnitFixtures.base(c, product);
    }
  }

  // U1
  @Test
  @TestSecurity(
      user = "selling-new",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-new")})
  void aNewProductIsSoldByItsOwnUnitAlone() throws SQLException {
    Shop s = shop("selling-new");
    long ham =
        create(body("Hamonado", by(s.pack()), "0"))
            .then()
            .statusCode(201)
            .body("sellingUnits.unit", contains("pack"))
            .body("sellingUnits.unitId", contains((int) s.pack()))
            .body("sellingUnits.fractional", contains(false))
            .body("sellingUnits.contains", contains(1))
            .body("sellingUnits.price", contains(120.0f))
            .body("sellingUnits.active", contains(true))
            .extract()
            .jsonPath()
            .getLong("id");
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items[0].sellingUnits.id", contains((int) base(ham)))
        .body("items[0].sellingUnits.unit", contains("pack"));
  }

  // U2
  @Test
  @TestSecurity(
      user = "selling-base-price",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-base-price")})
  void aSavedPriceIsTheBaseUnitsAndTheOldReleasesAlike() throws SQLException {
    Shop s = shop("selling-base-price");
    long ham = created(body("Hamonado", by(s.pack()), "0"));
    save(ham, body("Hamonado", by(s.pack()), "0").replace("120", "130.50"))
        .then()
        .statusCode(200)
        .body("price", is(130.5f))
        .body("sellingUnits.price", contains(130.5f))
        .body("sellingUnits.unit", contains("pack"));
    assertEquals(List.of("pack 1 130.50 true"), stored(ham));
    assertEquals(new BigDecimal("130.50"), legacyPrice(ham));
  }

  /** The body of a new selling unit; {@code contains} and {@code price} are JSON values. */
  static String sellingUnit(long unit, String contains, String price) {
    return "{\"unitId\":" + unit + ",\"contains\":" + contains + ",\"price\":" + price + "}";
  }

  static Response add(long product, String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .post("/api/products/" + product + "/selling-units");
  }

  static long added(long product, String body) {
    return add(product, body).then().statusCode(201).extract().jsonPath().getLong("id");
  }

  // U3
  @Test
  @TestSecurity(
      user = "selling-add",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-add")})
  void aBiggerUnitIsAddedWithWhatItContainsAndAPriceOfItsOwn() throws SQLException {
    Shop s = shop("selling-add");
    long ham = created(body("Hamonado", by(s.pack()), "0"));
    long big =
        add(ham, sellingUnit(s.crate(), "24", "2400"))
            .then()
            .statusCode(201)
            .body("unit", is("Case"))
            .body("unitId", is((int) s.crate()))
            .body("fractional", is(false))
            .body("contains", is(24))
            .body("price", is(2400.0f))
            .body("active", is(true))
            .extract()
            .jsonPath()
            .getLong("id");
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items[0].price", is(120.0f))
        .body("items[0].sellingUnits.id", contains((int) base(ham), (int) big))
        .body("items[0].sellingUnits.unit", contains("pack", "Case"))
        .body("items[0].sellingUnits.contains", contains(1, 24))
        .body("items[0].sellingUnits.price", contains(120.0f, 2400.0f));
    // A fractional unit over a fractional base, which takes any part of it.
    long rice = created(body("Rice", by(s.kg()), "0"));
    add(rice, sellingUnit(s.sack(), "25", "1500")).then().statusCode(201).body("fractional", is(true));
  }

  private static void refused(Response response, String field, String message) {
    response
        .then()
        .statusCode(422)
        .contentType("application/problem+json")
        .body("errors.keySet()", contains(field));
    if (message != null) response.then().body("errors.values()", contains(message));
  }

  // U5
  @Test
  @TestSecurity(
      user = "selling-bounds",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-bounds")})
  void whatABiggerUnitContainsAndCostsIsBounded() throws SQLException {
    Shop s = shop("selling-bounds");
    long ham = created(body("Hamonado", by(s.pack()), "0"));
    for (String contains : List.of("null", "1", "0", "-1", "1001", "2.5", "\"two\""))
      refused(add(ham, sellingUnit(s.crate(), contains, "2400")), "contains", null);
    refused(add(ham, "{\"unitId\":" + s.crate() + ",\"price\":2400}"), "contains", null);
    for (String price : List.of("null", "0", "-5", "1.005", "10000000000", "\"much\""))
      refused(add(ham, sellingUnit(s.crate(), "24", price)), "price", null);
    refused(add(ham, "{\"contains\":24,\"price\":2400}"), "unitId", null);
    assertEquals(List.of("pack 1 120.00 true"), stored(ham));
    // The two ends are taken.
    add(ham, sellingUnit(s.crate(), "2", "0.01")).then().statusCode(201);
    add(ham, sellingUnit(s.pc(), "1000", "9999999999.99")).then().statusCode(201);
  }

  // U6
  @Test
  @TestSecurity(
      user = "selling-unit-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-unit-refused")})
  void aUnitThatCannotBeABiggerUnitOfTheProductIsRefusedOnTheFieldAndNothingIsWritten()
      throws SQLException {
    Shop s = shop("selling-unit-refused");
    long ham = created(body("Hamonado", by(s.pack()), "0"));
    long box;
    try (Connection c = source.getConnection()) {
      box = UnitFixtures.unit(c, s.tenant(), "Box", false);
      TestSql.execute(c, "UPDATE unit SET active = false WHERE id = ?", box);
    }
    for (String id : List.of("0", "-1", "\"case\""))
      refused(
          add(ham, "{\"unitId\":" + id + ",\"contains\":24,\"price\":2400}"), "unitId", null);
    refused(add(ham, sellingUnit(box, "24", "2400")), "unitId", "This unit is retired");
    refused(
        add(ham, sellingUnit(s.pack(), "24", "2400")), "unitId", "This is the product's base unit");
    refused(
        add(ham, sellingUnit(s.sack(), "24", "2400")),
        "unitId",
        "A unit that takes fractions cannot contain whole units");
    add(ham, sellingUnit(9_999_999, "24", "2400"))
        .then()
        .statusCode(404)
        .body("detail", is("Not found"));
    add(9_999_999, sellingUnit(s.crate(), "24", "2400"))
        .then()
        .statusCode(404)
        .body("detail", is("Not found"));
    assertEquals(List.of("pack 1 120.00 true"), stored(ham));
    add(ham, sellingUnit(s.crate(), "24", "2400")).then().statusCode(201);
    refused(
        add(ham, sellingUnit(s.crate(), "12", "1200")),
        "unitId",
        "This product is already sold by this unit");
    assertEquals(List.of("pack 1 120.00 true", "Case 24 2400.00 true"), stored(ham));
  }

  // U8
  @Test
  @TestSecurity(
      user = "selling-many",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-many")})
  void aProductHasAtMostFiveSellingUnitsRetiredOnesToo() throws SQLException {
    Shop s = shop("selling-many");
    long ham = created(body("Hamonado", by(s.pack()), "0"));
    try (Connection c = source.getConnection()) {
      for (int i = 1; i <= 4; i++) {
        long unit = UnitFixtures.unit(c, s.tenant(), "Box " + i, false);
        long big = added(ham, sellingUnit(unit, "6", "700"));
        if (i == 1) SellingUnitFixtures.retire(c, big);
      }
    }
    var five = stored(ham);
    assertEquals(5, five.size());
    add(ham, sellingUnit(s.crate(), "24", "2400"))
        .then()
        .statusCode(409)
        .contentType("application/problem+json")
        .body("detail", is("A product has at most 5 selling units"));
    assertEquals(five, stored(ham));
  }

  static Response edit(long product, long sellingUnit, String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .put("/api/products/" + product + "/selling-units/" + sellingUnit);
  }

  static String priced(String price, boolean active) {
    return "{\"price\":" + price + ",\"active\":" + active + "}";
  }

  // U4
  @Test
  @TestSecurity(
      user = "selling-edit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-edit")})
  void aSellingUnitIsRepricedAndRetiredAndWhatItContainsNeverChanges() throws SQLException {
    Shop s = shop("selling-edit");
    long ham = created(body("Hamonado", by(s.pack()), "0"));
    long big = added(ham, sellingUnit(s.crate(), "24", "2400"));
    edit(ham, big, "{\"price\":2500,\"contains\":12,\"unitId\":" + s.pc() + "}")
        .then()
        .statusCode(200)
        .body("id", is((int) big))
        .body("unit", is("Case"))
        .body("contains", is(24))
        .body("price", is(2500.0f))
        .body("active", is(true));
    edit(ham, big, priced("2500", false)).then().statusCode(200).body("active", is(false));
    // Left out, whether it is in use stays.
    edit(ham, big, "{\"price\":2600}").then().statusCode(200).body("active", is(false));
    assertEquals(List.of("pack 1 120.00 true", "Case 24 2600.00 false"), stored(ham));
    assertEquals(new BigDecimal("120.00"), legacyPrice(ham));

    // The base unit's price is the product's, and it can be retired: by the Case only.
    edit(ham, base(ham), priced("125", false)).then().statusCode(200).body("contains", is(1));
    assertEquals(List.of("pack 1 125.00 false", "Case 24 2600.00 false"), stored(ham));
    assertEquals(new BigDecimal("125.00"), legacyPrice(ham));
    edit(ham, 9_999_999, priced("125", true))
        .then()
        .statusCode(404)
        .body("detail", is("Not found"));
    edit(9_999_999, big, priced("125", true))
        .then()
        .statusCode(404)
        .body("detail", is("Not found"));
  }

  // U5
  @Test
  @TestSecurity(
      user = "selling-edit-bounds",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-edit-bounds")})
  void aSavedSellingUnitsPriceIsBoundedAndItsUseIsTrueOrFalse() throws SQLException {
    Shop s = shop("selling-edit-bounds");
    long ham = created(body("Hamonado", by(s.pack()), "0"));
    for (String price : List.of("null", "0", "-5", "1.005", "10000000000", "\"much\""))
      refused(edit(ham, base(ham), priced(price, false)), "price", null);
    refused(edit(ham, base(ham), "{\"price\":125,\"active\":\"often\"}"), "active", null);
    assertEquals(List.of("pack 1 120.00 true"), stored(ham));
    edit(ham, base(ham), priced("125", true)).then().statusCode(200);
  }

  // U7
  @Test
  @TestSecurity(
      user = "selling-restore",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-restore")})
  void aRetiredUnitLeavesItsPlaceAndIsNotRestoredBesideTheOneThatTookIt() throws SQLException {
    Shop s = shop("selling-restore");
    long ham = created(body("Hamonado", by(s.pack()), "0"));
    long first = added(ham, sellingUnit(s.crate(), "24", "2400"));
    edit(ham, first, priced("2400", false)).then().statusCode(200);
    long second = added(ham, sellingUnit(s.crate(), "12", "1300"));
    refused(
        edit(ham, first, priced("2500", true)),
        "active",
        "This product is already sold by this unit");
    assertEquals(
        List.of("pack 1 120.00 true", "Case 24 2400.00 false", "Case 12 1300.00 true"),
        stored(ham));
    // The one in use is saved as such again, and the first comes back once it is retired.
    edit(ham, second, priced("1300", true)).then().statusCode(200);
    edit(ham, second, priced("1300", false)).then().statusCode(200);
    edit(ham, first, priced("2400", true)).then().statusCode(200).body("active", is(true));
  }

  // U7: a retired unit is not added to a product, but what a product was sold by comes back.
  @Test
  @TestSecurity(
      user = "selling-restore-retired",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-restore-retired")})
  void aSellingUnitIsRestoredAlsoWhenItsOwnUnitIsRetiredByNow() throws SQLException {
    Shop s = shop("selling-restore-retired");
    long ham = created(body("Hamonado", by(s.pack()), "0"));
    long big = added(ham, sellingUnit(s.crate(), "24", "2400"));
    edit(ham, big, priced("2400", false)).then().statusCode(200);
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE unit SET active = false WHERE id = ?", s.crate());
    }
    edit(ham, big, priced("2400", true)).then().statusCode(200).body("active", is(true));
    assertEquals(List.of("pack 1 120.00 true", "Case 24 2400.00 true"), stored(ham));
  }

  private int entries(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.entries(c, tenant).size();
    }
  }

  /** A save on another unit, with another name and price, is refused and leaves everything. */
  private void theUnitStays(Shop s, long product, long unit) throws SQLException {
    var before = stored(product);
    var price = legacyPrice(product);
    int entries = entries(s.tenant());
    save(product, body("Renamed", by(unit), "0").replace("120", "99"))
        .then()
        .statusCode(409)
        .contentType("application/problem+json")
        .body("detail", is("Base unit cannot change while the product has bigger selling units"));
    assertEquals(before, stored(product));
    assertEquals(price, legacyPrice(product));
    assertEquals(entries, entries(s.tenant()));
    given().basePath("").get("/api/products?q=Renamed").then().body("items.size()", is(0));
  }

  // U9
  @Test
  @TestSecurity(
      user = "selling-base-fixed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-base-fixed")})
  void theBaseUnitStaysOnceTheProductHasABiggerUnitRetiredOrNot() throws SQLException {
    Shop s = shop("selling-base-fixed");
    long ham = created(body("Hamonado", by(s.pack()), "0"));
    long big = added(ham, sellingUnit(s.crate(), "24", "2400"));
    theUnitStays(s, ham, s.pc());
    // To the very unit the bigger one uses: this refusal, not the index's.
    theUnitStays(s, ham, s.crate());
    long rice = created(body("Rice", by(s.kg()), "0"));
    added(rice, sellingUnit(s.sack(), "25", "1500"));
    theUnitStays(s, rice, s.pc());
    edit(ham, big, priced("2400", false)).then().statusCode(200);
    theUnitStays(s, ham, s.pc());
    // Everything else about the product still changes.
    save(ham, body("Hamonado Special", by(s.pack()), "0")).then().statusCode(200);
  }

  // U9: both refusals hold, and the one from before bigger units is the one given.
  @Test
  @TestSecurity(
      user = "selling-base-ordered",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-base-ordered")})
  void anOrderedProductWithABiggerUnitIsRefusedAnotherBaseUnitForTheOrder() throws SQLException {
    Shop s = shop("selling-base-ordered");
    long ham = created(body("Hamonado", by(s.pack()), "0"));
    added(ham, sellingUnit(s.crate(), "24", "2400"));
    theUnitStays(s, ham, s.pc());
    try (Connection c = source.getConnection()) {
      ReportFixtures.order(
          c,
          s.tenant(),
          ReportFixtures.reseller(c, s.tenant(), "Rosa", "+639171234567"),
          1,
          "placed",
          LocalDate.parse("2026-12-24"),
          Instant.parse("2026-12-22T01:00:00Z"),
          false,
          "",
          new ReportFixtures.Line(ham, "Hamonado", "pack", "2", "120"));
    }
    save(ham, body("Hamonado", by(s.pc()), "0"))
        .then()
        .statusCode(409)
        .body("detail", is("Unit cannot change after ordering"));
  }

  // U9
  @Test
  @TestSecurity(
      user = "selling-base-moves",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-base-moves")})
  void aProductSoldByItsBaseUnitAloneChangesItAndItsSellingUnitFollows() throws SQLException {
    Shop s = shop("selling-base-moves");
    long ham = created(body("Hamonado", by(s.pack()), "0"));
    long base = base(ham);
    save(ham, body("Hamonado", by(s.kg()), "0.5").replace("120", "99"))
        .then()
        .statusCode(200)
        .body("unit", is("kg"))
        .body("unitId", is((int) s.kg()))
        .body("sellingUnits.id", contains((int) base))
        .body("sellingUnits.unitId", contains((int) s.kg()));
    assertEquals(List.of("kg 1 99.00 true"), stored(ham));
  }
}
