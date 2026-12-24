package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.addTo;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.edit;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.priced;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.sellingUnit;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The variants of a product, each with selling units of its own (plan PI10, V1 to V13). */
@QuarkusTest
class VariantApiTest {
  @Inject AgroalDataSource source;

  private SizeShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return SizeShop.make(c, subject);
    }
  }

  /** What a variant is sold by, as {@code "unit contains price active"}. */
  private List<String> soldBy(long variant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return SellingUnitFixtures.ofVariant(c, variant);
    }
  }

  private static int i(long id) {
    return (int) id;
  }

  private static void refused(Response response, String field, String message) {
    response
        .then()
        .statusCode(422)
        .contentType("application/problem+json")
        .body("errors.keySet()", contains(field));
    if (message != null) response.then().body("errors.values()", contains(message));
  }

  static String newVariant(String label, String price) {
    return "{\"label\":\"" + label + "\",\"price\":" + price + "}";
  }

  static Response create(long product, String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .post("/api/products/" + product + "/variants");
  }

  static String variant(String label, boolean active) {
    return "{\"label\":\"" + label + "\",\"active\":" + active + "}";
  }

  static Response save(long product, long variant, String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .put("/api/products/" + product + "/variants/" + variant);
  }

  /** A product's variants, as {@code "label active"}. */
  private List<String> variantsOf(long product) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.rows(
              c,
              "SELECT label, active FROM product_variant WHERE product_id = ? ORDER BY id",
              product)
          .stream()
          .map(v -> v.get("label") + " " + v.get("active"))
          .toList();
    }
  }

  private static void conflict(Response response, String detail) {
    response
        .then()
        .statusCode(409)
        .contentType("application/problem+json")
        .body("detail", is(detail));
  }

  // V1
  @Test
  @TestSecurity(
      user = "variant-created",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-created")})
  void aNewVariantIsSoldByTheProductsBaseUnitAtThePriceSent() throws SQLException {
    SizeShop s = shop("variant-created");
    int added =
        create(s.ham(), newVariant(" 1 kg ", "430.5"))
            .then()
            .statusCode(201)
            .body("keySet()", containsInAnyOrder("id", "productId", "label", "active"))
            .body("productId", is(i(s.ham())))
            .body("label", is("1 kg"))
            .body("active", is(true))
            .extract()
            .path("id");
    assertEquals(List.of("pack 1 430.50 true"), soldBy(added));
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items[0].variants.id", contains(i(s.small()), i(s.large()), added))
        .body("items[0].variants.productId", everyItem(is(i(s.ham()))))
        .body("items[0].variants.label", contains("250 g", "500 g", "1 kg"))
        .body("items[0].variants.active", everyItem(is(true)))
        .body("items[0].sellingUnits.variantId", contains(i(s.small()), i(s.large()), added))
        .body("items[0].sellingUnits.variantLabel", contains("250 g", "500 g", "1 kg"))
        .body("items[0].sellingUnits.contains", contains(1, 1, 1))
        .body("items[1].variants.label", contains(""));
  }

  // V2
  @Test
  @TestSecurity(
      user = "variant-unlabelled",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-unlabelled")})
  void aSecondVariantWaitsForTheFirstOnesLabel() throws SQLException {
    SizeShop s = shop("variant-unlabelled");
    conflict(
        create(s.rice(), newVariant("5 kg", "300")), "Give the existing variant a label first");
    assertEquals(List.of(" true"), variantsOf(s.rice()));
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c, "UPDATE product_variant SET label = '1 kg' WHERE product_id = ?", s.rice());
    }
    create(s.rice(), newVariant("5 kg", "300")).then().statusCode(201);
    assertEquals(List.of("1 kg true", "5 kg true"), variantsOf(s.rice()));
  }

  private static final String SAME_LABEL = "An active variant already has this label";

  // V4
  @Test
  @TestSecurity(
      user = "variant-twin",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-twin")})
  void aNewVariantHasALabelNoActiveOneHas() throws SQLException {
    SizeShop s = shop("variant-twin");
    conflict(create(s.ham(), newVariant("500 G", "230")), SAME_LABEL);
    conflict(create(s.ham(), newVariant(" 500 g ", "230")), SAME_LABEL);
    assertEquals(List.of("250 g true", "500 g true"), variantsOf(s.ham()));
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE product_variant SET active = false WHERE id = ?", s.large());
    }
    create(s.ham(), newVariant("500 G", "230")).then().statusCode(201);
    assertEquals(List.of("250 g true", "500 g false", "500 G true"), variantsOf(s.ham()));
  }

  // V5
  @Test
  @TestSecurity(
      user = "variant-most",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-most")})
  void aProductHasAtMostTwentyVariantsRetiredOnesIncluded() throws SQLException {
    SizeShop s = shop("variant-most");
    try (Connection c = source.getConnection()) {
      for (int n = 3; n <= 19; n++) CatalogFixtures.variant(c, s.ham(), "Size " + n, "100");
      TestSql.execute(c, "UPDATE product_variant SET active = false WHERE id = ?", s.small());
    }
    create(s.ham(), newVariant("Size 20", "100")).then().statusCode(201);
    conflict(
        create(s.ham(), newVariant("Size 21", "100")), "A product has at most 20 variants");
    assertEquals(20, variantsOf(s.ham()).size());
  }

  /** Bodies of a new variant whose label is refused; no answer may repeat one. */
  private static final List<String> BAD_LABELS =
      List.of(
          "{\"price\":100}",
          "{\"label\":null,\"price\":100}",
          newVariant("", "100"),
          newVariant("   ", "100"),
          newVariant("q".repeat(41), "100"));

  // V8
  @Test
  @TestSecurity(
      user = "variant-bad-create",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-bad-create")})
  void aNewVariantNeedsALabelAndAPriceWithinTheirBounds() throws SQLException {
    SizeShop s = shop("variant-bad-create");
    for (String body : BAD_LABELS) {
      refused(create(s.ham(), body), "label", null);
      create(s.ham(), body).then().body(not(containsString("qqq")));
    }
    for (String price : List.of("null", "0", "-7731", "77.125", "10000000000"))
      refused(create(s.ham(), newVariant("1 kg", price)), "price", null);
    for (String price : List.of("-7731", "77.125", "10000000000"))
      create(s.ham(), newVariant("1 kg", price))
          .then()
          .body(not(containsString(price.replace("-", ""))));
    refused(create(s.ham(), "{\"label\":\"1 kg\"}"), "price", null);
    assertEquals(List.of("250 g true", "500 g true"), variantsOf(s.ham()));

    // The bounds themselves are allowed, and a label is only ever text.
    create(s.ham(), newVariant("q".repeat(40), "0.01")).then().statusCode(201);
    create(s.ham(), newVariant("'; --", "9999999999.99")).then().statusCode(201);
    assertEquals(
        List.of("250 g true", "500 g true", "q".repeat(40) + " true", "'; -- true"),
        variantsOf(s.ham()));
  }

  // V9
  @Test
  @TestSecurity(
      user = "variant-nowhere",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-nowhere")})
  void aVariantOfAnUnknownProductIsNotFound() throws SQLException {
    SizeShop s = shop("variant-nowhere");
    create(9_999_999, newVariant("1 kg", "430"))
        .then()
        .statusCode(404)
        .body("detail", is("Not found"));
    create(s.ham(), newVariant("1 kg", "430")).then().statusCode(201);
  }

  // V3
  @Test
  @TestSecurity(
      user = "variant-saved",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-saved")})
  void aVariantIsRenamedRetiredAndRestored() throws SQLException {
    SizeShop s = shop("variant-saved");
    save(s.ham(), s.large(), variant(" Half kilo ", true))
        .then()
        .statusCode(200)
        .body("keySet()", containsInAnyOrder("id", "productId", "label", "active"))
        .body("id", is(i(s.large())))
        .body("productId", is(i(s.ham())))
        .body("label", is("Half kilo"))
        .body("active", is(true));
    save(s.ham(), s.large(), variant("Half kilo", false))
        .then()
        .statusCode(200)
        .body("active", is(false));
    assertEquals(List.of("250 g true", "Half kilo false"), variantsOf(s.ham()));
    // What it is sold by stays as it was, for the day it is restored.
    assertEquals(List.of("pack 1 220.00 true"), soldBy(s.large()));
    save(s.ham(), s.large(), variant("HALF KILO", true)).then().statusCode(200);
    assertEquals(List.of("250 g true", "HALF KILO true"), variantsOf(s.ham()));
  }

  // V3
  @Test
  @TestSecurity(
      user = "variant-no-label",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-no-label")})
  void onlyASoleVariantMayHaveNoLabel() throws SQLException {
    SizeShop s = shop("variant-no-label");
    long rice = unlabelled(s.rice());
    save(s.rice(), rice, variant("5 kg", true)).then().statusCode(200);
    save(s.rice(), rice, variant("  ", true)).then().statusCode(200).body("label", is(""));
    String more = "Give this variant a label: the product has more than one";
    refused(save(s.ham(), s.large(), variant("", true)), "label", more);
    refused(save(s.ham(), s.large(), variant(" ", false)), "label", more);
    save(s.ham(), s.small(), variant("250 g", false)).then().statusCode(200);
    refused(save(s.ham(), s.large(), variant("", true)), "label", more);
    assertEquals(List.of("250 g false", "500 g true"), variantsOf(s.ham()));
  }

  // V3: the JSON escapes of a no-break space and of a zero-width space.
  @Test
  @TestSecurity(
      user = "variant-unseen",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-unseen")})
  void aLabelNobodyCanSeeIsNoLabel() throws SQLException {
    SizeShop s = shop("variant-unseen");
    long rice = unlabelled(s.rice());
    String more = "Give this variant a label: the product has more than one";
    for (String unseen : List.of("\\u00a0", "\\u200b")) {
      save(s.rice(), rice, variant(unseen, true)).then().statusCode(200).body("label", is(""));
      conflict(
          create(s.rice(), newVariant("5 kg", "300")), "Give the existing variant a label first");
      refused(save(s.ham(), s.large(), variant(unseen, true)), "label", more);
      refused(create(s.ham(), newVariant(unseen, "300")), "label", more);
    }
  }

  // V4
  @Test
  @TestSecurity(
      user = "variant-twin-saved",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-twin-saved")})
  void aVariantIsNotRenamedOrRestoredToTheLabelOfAnActiveOne() throws SQLException {
    SizeShop s = shop("variant-twin-saved");
    conflict(save(s.ham(), s.large(), variant("250 G", true)), SAME_LABEL);
    assertEquals(List.of("250 g true", "500 g true"), variantsOf(s.ham()));
    save(s.ham(), s.large(), variant("250 G", false)).then().statusCode(200);
    conflict(save(s.ham(), s.large(), variant("250 G", true)), SAME_LABEL);
    save(s.ham(), s.small(), variant("250 g", false)).then().statusCode(200);
    save(s.ham(), s.large(), variant("250 G", true)).then().statusCode(200);
    assertEquals(List.of("250 g false", "250 G true"), variantsOf(s.ham()));
  }

  // V8
  @Test
  @TestSecurity(
      user = "variant-bad-save",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-bad-save")})
  void aSavedVariantNeedsALabelWithinItsBoundsAndSaysWhetherItIsInUse() throws SQLException {
    SizeShop s = shop("variant-bad-save");
    for (String body :
        List.of(
            "{\"active\":true}",
            "{\"label\":null,\"active\":true}",
            variant("q".repeat(41), true))) {
      var response = save(s.ham(), s.large(), body);
      refused(response, "label", null);
      response.then().body(not(containsString("qqq")));
    }
    refused(save(s.ham(), s.large(), "{\"label\":\"500 g\"}"), "active", null);
    refused(save(s.ham(), s.large(), "{\"label\":\"500 g\",\"active\":null}"), "active", null);
    assertEquals(List.of("250 g true", "500 g true"), variantsOf(s.ham()));
    save(s.ham(), s.large(), variant("q".repeat(40), true)).then().statusCode(200);
    save(s.ham(), s.large(), variant("'; --", true)).then().statusCode(200);
    assertEquals(List.of("250 g true", "'; -- true"), variantsOf(s.ham()));
  }

  // V9
  @Test
  @TestSecurity(
      user = "variant-nowhere-saved",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-nowhere-saved")})
  void onlyAVariantOfTheProductItIsSavedUnderIsFound() throws SQLException {
    SizeShop s = shop("variant-nowhere-saved");
    String retired = variant("Half kilo", false);
    for (Response response :
        List.of(
            save(9_999_999, s.large(), retired),
            save(s.ham(), 9_999_999, retired),
            save(s.rice(), s.large(), retired)))
      response.then().statusCode(404).body("detail", is("Not found"));
    assertEquals(List.of("250 g true", "500 g true"), variantsOf(s.ham()));
    save(s.ham(), s.large(), retired).then().statusCode(200);
  }

  // PV1: null, never one variant's price standing for the product.
  @Test
  @TestSecurity(
      user = "variant-price",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-price")})
  void aProductHasAPriceOfItsOwnOnlyWhileItHasOneVariant() throws SQLException {
    SizeShop s = shop("variant-price");
    String price = "items.find { it.id == " + s.ham() + " }.price";
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items.find { it.id == " + s.rice() + " }.price", notNullValue())
        .body(price, nullValue());
    save(s.ham(), s.large(), variant("500 g", false)).then().statusCode(200);
    given().basePath("").get("/api/products").then().statusCode(200).body(price, nullValue());
  }

  // V10
  @Test
  @TestSecurity(
      user = "variant-sold",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-sold")})
  void aSellingUnitIsAddedToTheVariantItNames() throws SQLException {
    SizeShop s = shop("variant-sold");
    long big =
        addTo(s.ham(), s.large(), sellingUnit(s.crate(), "12", "2500"))
            .then()
            .statusCode(201)
            .body("variantId", is(i(s.large())))
            .body("unit", is("Case"))
            .extract()
            .jsonPath()
            .getLong("id");
    assertEquals(List.of("pack 1 120.00 true"), soldBy(s.small()));
    assertEquals(List.of("pack 1 220.00 true", "Case 12 2500.00 true"), soldBy(s.large()));
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .statusCode(200)
        .body(
            "items[0].sellingUnits.id",
            contains(i(s.smallPack()), i(s.largePack()), i(big)))
        .body(
            "items[0].sellingUnits.variantId",
            contains(i(s.small()), i(s.large()), i(s.large())));
  }

  // V10: by variant, so a unit added to the first one later is not after the second's.
  @Test
  @TestSecurity(
      user = "variant-sold-order",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-sold-order")})
  void aProductsSellingUnitsAreListedByVariantEachWithItsBaseFirst() throws SQLException {
    SizeShop s = shop("variant-sold-order");
    addTo(s.ham(), s.large(), sellingUnit(s.crate(), "12", "2500")).then().statusCode(201);
    addTo(s.ham(), s.small(), sellingUnit(s.crate(), "24", "2700")).then().statusCode(201);
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("items[0].sellingUnits.contains", contains(1, 24, 1, 12))
        .body(
            "items[0].sellingUnits.variantId",
            contains(i(s.small()), i(s.small()), i(s.large()), i(s.large())));
  }

  private static final String ALREADY_SOLD = "This variant is already sold by this unit";

  // V12
  @Test
  @TestSecurity(
      user = "variant-already-sold",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-already-sold")})
  void eachVariantIsSoldOnceByAUnitThatAnotherVariantMayBeSoldByToo() throws SQLException {
    SizeShop s = shop("variant-already-sold");
    String crate = sellingUnit(s.crate(), "24", "2700");
    addTo(s.ham(), s.small(), crate).then().statusCode(201);
    long second =
        addTo(s.ham(), s.large(), crate).then().statusCode(201).extract().jsonPath().getLong("id");
    refused(addTo(s.ham(), s.small(), crate), "unitId", ALREADY_SOLD);
    refused(addTo(s.ham(), s.large(), crate), "unitId", ALREADY_SOLD);

    edit(s.ham(), second, priced("2700", false)).then().statusCode(200);
    addTo(s.ham(), s.large(), sellingUnit(s.crate(), "12", "2500")).then().statusCode(201);
    refused(edit(s.ham(), second, priced("2700", true)), "active", ALREADY_SOLD);
    assertEquals(
        List.of("pack 1 220.00 true", "Case 24 2700.00 false", "Case 12 2500.00 true"),
        soldBy(s.large()));
  }

  // V13
  @Test
  @TestSecurity(
      user = "variant-most-units",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-most-units")})
  void aVariantHasAtMostFiveSellingUnitsHoweverManyTheProductHas() throws SQLException {
    SizeShop s = shop("variant-most-units");
    try (Connection c = source.getConnection()) {
      long third = CatalogFixtures.variant(c, s.ham(), "1 kg", "430");
      for (long variant : new long[] {s.small(), s.large(), third})
        SellingUnitFixtures.sold(c, variant, s.crate(), 24, "2700");
      for (int box = 1; box <= 3; box++) {
        long unit = UnitFixtures.unit(c, s.tenant(), "Box " + box, false);
        long added =
            addTo(s.ham(), s.large(), sellingUnit(unit, "6", "1300"))
                .then()
                .statusCode(201)
                .extract()
                .jsonPath()
                .getLong("id");
        if (box == 1) SellingUnitFixtures.retire(c, added);
      }
      long tray = UnitFixtures.unit(c, s.tenant(), "Tray", false);
      addTo(s.ham(), s.large(), sellingUnit(tray, "10", "2100"))
          .then()
          .statusCode(409)
          .contentType("application/problem+json")
          .body("detail", is("A variant has at most 5 selling units"));
      assertEquals(5, soldBy(s.large()).size());
      addTo(s.ham(), s.small(), sellingUnit(tray, "10", "1100")).then().statusCode(201);
    }
  }

  // V8, V9
  @Test
  @TestSecurity(
      user = "variant-unnamed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-unnamed")})
  void aSellingUnitNamesAVariantOfItsOwnProduct() throws SQLException {
    SizeShop s = shop("variant-unnamed");
    String crate = sellingUnit(s.crate(), "24", "2700");
    refused(SellingUnitApiTest.post(s.ham(), crate), "variantId", null);
    refused(
        SellingUnitApiTest.post(s.ham(), "{\"variantId\":null," + crate.substring(1)),
        "variantId",
        null);
    for (long variant : new long[] {0, -1})
      refused(addTo(s.ham(), variant, crate), "variantId", null);
    for (long variant : new long[] {9_999_999, unlabelled(s.rice())})
      addTo(s.ham(), variant, crate).then().statusCode(404).body("detail", is("Not found"));
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .body("items[0].sellingUnits.unit", contains("pack", "pack"));
    addTo(s.ham(), s.small(), crate).then().statusCode(201);
  }

  private long unlabelled(long product) throws SQLException {
    try (Connection c = source.getConnection()) {
      return CatalogFixtures.firstVariant(c, product);
    }
  }

  // V11
  @Test
  @TestSecurity(
      user = "variant-product-price",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-product-price")})
  void aPriceSentWithAProductIsRefusedAndChangesNothing() throws SQLException {
    SizeShop s = shop("variant-product-price");
    String rice = "{\"name\":\"Red rice\"," + CatalogFixtures.inUnit("kg") + ",\"minOrderQuantity\":2";
    String before = given().basePath("").get("/api/products").asString();
    for (long product : new long[] {s.rice(), s.ham()})
      for (String price : List.of("99", "120", "0", "1.005"))
        refused(
            ProductUnitApiTest.save(product, rice + ",\"price\":" + price + "}"),
            "price",
            "Change a price on its selling unit");
    assertEquals(before, given().basePath("").get("/api/products").asString());

    ProductUnitApiTest.save(s.rice(), rice + ",\"active\":false}")
        .then()
        .statusCode(200)
        .body("name", is("Red rice"))
        .body("minOrderQuantity", is(2))
        .body("active", is(false))
        .body("sellingUnits.price", contains(99.99f));
    ProductUnitApiTest.create(rice.replace("Red", "Black") + ",\"price\":61.5}")
        .then()
        .statusCode(201)
        .body("price", is(61.5f))
        .body("sellingUnits.price", contains(61.5f));
  }

  // B1
  @Test
  @TestSecurity(
      user = "variant-base-moves",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-base-moves")})
  void aNewUnitOfAProductIsTheBaseOfEveryVariantRetiredOrNot() throws SQLException {
    SizeShop s = shop("variant-base-moves");
    save(s.ham(), s.large(), variant("500 g", false)).then().statusCode(200);
    ProductUnitApiTest.save(s.ham(), "{\"name\":\"Hamonado\"," + CatalogFixtures.inUnit("kg") + "}")
        .then()
        .statusCode(200)
        .body("unit", is("kg"))
        .body("sellingUnits.unit", contains("kg", "kg"));
    assertEquals(List.of("kg 1 120.00 true"), soldBy(s.small()));
    assertEquals(List.of("kg 1 220.00 true"), soldBy(s.large()));
  }

  /** A save of the product on another unit is refused, moves nothing and records nothing. */
  private void theUnitStays(SizeShop s, long product, String detail) throws SQLException {
    var before = everyUnit(s, product);
    ProductUnitApiTest.save(product, "{\"name\":\"Moved\"," + CatalogFixtures.inUnit("pc") + "}")
        .then()
        .statusCode(409)
        .contentType("application/problem+json")
        .body("detail", is(detail));
    assertEquals(before, everyUnit(s, product));
  }

  /** What the product is sold by, and how many entries the business's audit log has. */
  private List<Object> everyUnit(SizeShop s, long product) throws SQLException {
    try (Connection c = source.getConnection()) {
      return List.of(
          SellingUnitFixtures.of(c, product), AuditRows.entries(c, s.tenant()).size());
    }
  }

  // B2
  @Test
  @TestSecurity(
      user = "variant-base-fixed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-base-fixed")})
  void theUnitStaysOnceAnyVariantHasABiggerUnitOrIsOnALine() throws SQLException {
    SizeShop s = shop("variant-base-fixed");
    String bigger = "Base unit cannot change while the product has bigger selling units";
    String ordered = "Unit cannot change after ordering";
    long red;
    try (Connection c = source.getConnection()) {
      long crate = SellingUnitFixtures.sold(c, s.large(), s.crate(), 12, "2500");
      theUnitStays(s, s.ham(), bigger);
      SellingUnitFixtures.retire(c, crate);
      theUnitStays(s, s.ham(), bigger);
      red = SellingUnitFixtures.baseOf(c, CatalogFixtures.variant(c, s.rice(), "Red", "44"));
    }
    // Only a quote names the rice's second variant, and only an order the ham's.
    SellingUnitQuoteApiTest.create(s.base().ben(), SellingUnitOrderingApiTest.by(red, "1"))
        .then()
        .statusCode(201);
    theUnitStays(s, s.rice(), ordered);
    SellingUnitOrderingApiTest.placed(
        s.ben(), SellingUnitOrderingApiTest.by(s.largePack(), "1"));
    theUnitStays(s, s.ham(), ordered);
  }
}
