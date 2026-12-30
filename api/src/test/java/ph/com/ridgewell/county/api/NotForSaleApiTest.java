package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.RecipeApi.createNotForSale;
import static ph.com.ridgewell.county.api.RecipeApi.notForSale;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.added;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.edit;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.priced;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.sellingUnit;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.by;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.place;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Products that are not for sale (plan PI13, A8 to A12, A41 and A42). */
@QuarkusTest
class NotForSaleApiTest {
  @Inject AgroalDataSource source;

  private StockShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return StockShop.make(c, subject);
    }
  }

  private long unit(StockShop s, String code) throws SQLException {
    try (Connection c = source.getConnection()) {
      return UnitFixtures.seeded(c, s.tenant(), code);
    }
  }

  private List<Object> stored(StockShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return s.stored(c);
    }
  }

  // A8
  @Test
  @TestSecurity(
      user = "not-for-sale-created",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "not-for-sale-created")})
  void aProductThatIsNotForSaleIsInUseAndItsOnlyUnitHasNoPriceAndIsRetired() throws SQLException {
    var s = shop("not-for-sale-created");
    long kilo = unit(s, "kg");
    int flour =
        createNotForSale(notForSale(" Flour ", kilo))
            .then()
            .statusCode(201)
            .body("name", is("Flour"))
            .body("unit", is("Kilo"))
            .body("active", is(true))
            .body("price", is(0.0f))
            .body("minOrderQuantity", is(0))
            .body("variants.label", contains(""))
            .body("variants.active", contains(true))
            .body("sellingUnits.unitId", contains((int) kilo))
            .body("sellingUnits.contains", contains(1))
            .body("sellingUnits.price", contains(0.0f))
            .body("sellingUnits.active", contains(false))
            .extract()
            .path("id");
    given()
        .basePath("")
        .get("/api/products?q=flour")
        .then()
        .statusCode(200)
        .body("items.id", contains(flour))
        .body("items[0].sellingUnits.active", contains(false));
  }

  // A9
  @Test
  @TestSecurity(
      user = "not-for-sale-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "not-for-sale-refused")})
  void aProductThatIsNotForSaleNamesItselfAndAUnitAndNoPrice() throws SQLException {
    var s = shop("not-for-sale-refused");
    long kilo = unit(s, "kg");
    long pc = unit(s, "pc");
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE unit SET active = false WHERE id = ?", pc);
    }
    var before = stored(s);
    var refused = new LinkedHashMap<String, String>();
    refused.put(notForSale(" ", kilo), "name");
    refused.put("{\"unitId\":" + kilo + "}", "name");
    refused.put(notForSale("f".repeat(81), kilo), "name");
    refused.put("{\"name\":\"Flour\"}", "unitId");
    refused.put(notForSale("Flour", 0), "unitId");
    refused.put(notForSale("Flour", -1), "unitId");
    refused.put(notForSale("Flour", pc), "unitId");
    refused.put("{\"name\":\"Flour\",\"unitId\":" + kilo + ",\"price\":50}", "price");
    refused.put("{\"name\":\"Flour\",\"unitId\":" + kilo + ",\"price\":0}", "price");
    refused.put(
        "{\"name\":\"Flour\",\"unitId\":" + kilo + ",\"minOrderQuantity\":0}", "minOrderQuantity");
    for (var each : refused.entrySet())
      createNotForSale(each.getKey())
          .then()
          .statusCode(422)
          .body("errors.keySet()", contains(each.getValue()));
    assertEquals(before, stored(s));
    createNotForSale("{\"name\":\"Flour\",\"unitId\":" + kilo + ",\"price\":50}")
        .then()
        .body("errors.price", is("A product that is not for sale has no price"));
    createNotForSale(notForSale("f".repeat(80), kilo)).then().statusCode(201);
  }

  // A9
  @Test
  @TestSecurity(
      user = "not-for-sale-taken",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "not-for-sale-taken")})
  void aNameInUseIsTheConflictOfEveryProductAndAnUnknownUnitIsNotFound() throws SQLException {
    var s = shop("not-for-sale-taken");
    var other = shop("not-for-sale-taken-" + UUID.randomUUID());
    long kilo = unit(s, "kg");
    var before = stored(s);
    var ofOther = stored(other);
    createNotForSale(notForSale("tocino", kilo))
        .then()
        .statusCode(409)
        .body("detail", is("A record with those details already exists"));
    for (long unit : new long[] {unit(other, "kg"), Long.MAX_VALUE})
      createNotForSale(notForSale("Flour", unit))
          .then()
          .statusCode(404)
          .body("detail", is("Not found"));
    assertEquals(before, stored(s));
    assertEquals(ofOther, stored(other));
    createNotForSale(notForSale("Flour", kilo)).then().statusCode(201);
  }

  private RecipeShop recipeShop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return RecipeShop.make(c, subject);
    }
  }

  /** The units a product is stored with, as {@code "name contains price active"}. */
  private List<String> sold(long product) throws SQLException {
    try (Connection c = source.getConnection()) {
      return SellingUnitFixtures.of(c, product);
    }
  }

  // A42
  @Test
  @TestSecurity(
      user = "not-for-sale-price-alone",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "not-for-sale-price-alone")})
  void aPriceAloneIsRefusedWhileAUnitHasNeverHadOne() throws SQLException {
    var pork = recipeShop("not-for-sale-price-alone").pork();
    for (String body :
        List.of(
            "{\"price\":50}", "{\"price\":50,\"active\":null}", "{\"price\":50,\"active\":false}")) {
      edit(pork.product(), pork.unit(), body)
          .then()
          .statusCode(422)
          .body("errors", is(Map.of("active", "Put it on sale to give it a price")));
      assertEquals(List.of("Kilo 1 0.00 false"), sold(pork.product()), body);
    }
  }

  // A42
  @Test
  @TestSecurity(
      user = "not-for-sale-retired",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "not-for-sale-retired")})
  void aRetiredUnitThatWasOnceSoldTakesAPriceAlone() throws SQLException {
    var pork = recipeShop("not-for-sale-retired").pork();
    edit(pork.product(), pork.unit(), priced("50", true)).then().statusCode(200);
    edit(pork.product(), pork.unit(), priced("50", false)).then().statusCode(200);
    edit(pork.product(), pork.unit(), "{\"price\":55}").then().statusCode(200);
    assertEquals(List.of("Kilo 1 55.00 false"), sold(pork.product()));
  }

  private static ValidatableResponse priceList(String token) {
    return given().basePath("").get("/api/order/" + token).then().statusCode(200);
  }

  // A10
  @Test
  @TestSecurity(
      user = "not-for-sale-sold",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "not-for-sale-sold")})
  void aPriceWithActivePutsTheUnitOnEveryResellersListAndRecordsBoth() throws SQLException {
    var s = recipeShop("not-for-sale-sold");
    var pork = s.pork();
    for (String price : List.of("0", "0.00", "-1"))
      edit(pork.product(), pork.unit(), priced(price, true))
          .then()
          .statusCode(422)
          .body("errors.keySet()", contains("price"));
    edit(pork.product(), pork.unit(), "{\"active\":true}")
        .then()
        .statusCode(422)
        .body("errors.keySet()", contains("price"));
    assertEquals(List.of("Kilo 1 0.00 false"), sold(pork.product()));

    edit(pork.product(), pork.unit(), priced("50", true))
        .then()
        .statusCode(200)
        .body("price", is(50.0f))
        .body("active", is(true));
    priceList(s.shop().benToken())
        .body(
            "products.find { it.name == 'Pork' }.sellingUnits.id",
            contains(Math.toIntExact(pork.unit())))
        .body("products.find { it.name == 'Pork' }.sellingUnits.price", contains(50.0f));
    try (Connection c = source.getConnection()) {
      var entry = AuditRows.only(c, s.tenant());
      assertEquals("selling_unit_updated", entry.get("action"));
      assertEquals(
          List.of("price 0.00 -> 50.00", "active false -> true"),
          AuditRows.changes(c, TestSql.id(entry)));
    }
  }

  // A11
  @Test
  void aResellersPriceListHasNoProductThatIsNotForSaleAndNoFieldOfOne() throws SQLException {
    var s = recipeShop("not-for-sale-list-" + UUID.randomUUID());
    try (Connection c = source.getConnection()) {
      CaseShop.putOnTier(
          c, s.shop().rosa(), SellingUnitFixtures.tier(c, s.tenant(), "Gold"));
    }
    for (String token : List.of(s.shop().rosaToken(), s.shop().benToken()))
      priceList(token)
          .body("products.name", contains("Tocino", "Longganisa", "Puto"))
          .body(
              "keySet()",
              containsInAnyOrder(
                  "businessName",
                  "resellerName",
                  "deliveryDate",
                  "cutoff",
                  "orderingOpen",
                  "opensAt",
                  "closesAt",
                  "products",
                  "recentOrders"))
          .body(
              "products[0].keySet()",
              containsInAnyOrder(
                  "id",
                  "name",
                  "unit",
                  "fractional",
                  "minOrderQuantity",
                  "orderedQuantity",
                  "sellingUnits"))
          .body(
              "products[0].sellingUnits[0].keySet()",
              containsInAnyOrder(
                  "id",
                  "variantId",
                  "variantLabel",
                  "unit",
                  "fractional",
                  "contains",
                  "price"));
  }

  /** The whole body of a refusal that names nothing. */
  private static String notFound(Response response) {
    return response.then().statusCode(404).body("detail", is("Not found")).extract().asString();
  }

  // A12, and the rest of A42
  @Test
  @TestSecurity(
      user = "not-for-sale-named",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "not-for-sale-named")})
  void aUnitThatWasNeverPricedIsUnknownOnAnOrderAndAQuoteLine() throws SQLException {
    var s = recipeShop("not-for-sale-named");
    var pork = s.pork();
    edit(pork.product(), pork.unit(), "{\"price\":50}").then().statusCode(422);
    String unknown = by(9_999_999, "1");
    String unpriced = by(pork.unit(), "1");
    long ben = s.shop().ben();
    String token = s.shop().benToken();
    assertEquals(notFound(place(token, unknown)), notFound(place(token, unpriced)));
    assertEquals(
        notFound(place(token, unknown, unknown)), notFound(place(token, unpriced, unpriced)));
    assertEquals(
        notFound(SellingUnitQuoteApiTest.create(ben, unknown)),
        notFound(SellingUnitQuoteApiTest.create(ben, unpriced)));
    assertEquals(
        notFound(SellingUnitQuoteApiTest.create(ben, unknown, unknown)),
        notFound(SellingUnitQuoteApiTest.create(ben, unpriced, unpriced)));

    edit(pork.product(), pork.unit(), priced("50", true)).then().statusCode(200);
    edit(pork.product(), pork.unit(), priced("50", false)).then().statusCode(200);
    for (var retired :
        List.of(place(token, unpriced), SellingUnitQuoteApiTest.create(ben, unpriced)))
      retired
          .then()
          .statusCode(422)
          .body(
              "errors",
              is(Map.of("lines[0].sellingUnitId", "Pork by the Kilo is no longer available")));
  }

  // A41
  @Test
  @TestSecurity(
      user = "not-for-sale-sack",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "not-for-sale-sack")})
  void aBiggerUnitIsForSaleWhileTheBaseOfItsVariantHasNoPrice() throws SQLException {
    var s = recipeShop("not-for-sale-sack");
    var pork = s.pork();
    long unit;
    try (Connection c = source.getConnection()) {
      unit = UnitFixtures.unit(c, s.tenant(), "Sack of 25", false);
    }
    int sack = Math.toIntExact(added(pork.product(), sellingUnit(unit, "25", "1200")));
    priceList(s.shop().benToken())
        .body("products.find { it.name == 'Pork' }.sellingUnits.id", contains(sack))
        .body("products.find { it.name == 'Pork' }.sellingUnits.price", contains(1200.0f));
    given()
        .basePath("")
        .get("/api/products?q=pork")
        .then()
        .statusCode(200)
        .body("items[0].price", is(0.0f))
        .body("items[0].sellingUnits.price", contains(0.0f, 1200.0f))
        .body("items[0].sellingUnits.active", contains(false, true));
  }
}
