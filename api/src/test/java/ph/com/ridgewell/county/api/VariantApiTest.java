package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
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
        .body("items.sellingUnits.size()", hasItem(2))
        .body("items[0].sellingUnits.unit", contains("pack", "pack"));
    addTo(s.ham(), s.small(), crate).then().statusCode(201);
  }

  private long unlabelled(long product) throws SQLException {
    try (Connection c = source.getConnection()) {
      return CatalogFixtures.firstVariant(c, product);
    }
  }
}
