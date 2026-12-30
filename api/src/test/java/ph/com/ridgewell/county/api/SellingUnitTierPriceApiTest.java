package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.edit;
import static ph.com.ridgewell.county.api.SellingUnitApiTest.priced;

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

/** A selling unit's own price under a tier (plan PI9, TP1 and TP2). */
@QuarkusTest
class SellingUnitTierPriceApiTest {
  @Inject AgroalDataSource source;

  /** Ham by the pack and the Case of 24, rice by the kg alone, and a tier. */
  record Shop(long ham, long pack, long crate, long rice, long kg, long tier) {}

  private Shop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, subject);
      long ham = ReportFixtures.product(c, tenant, "Hamonado", "pack", "120");
      long rice = ReportFixtures.product(c, tenant, "Rice", "kg", "60");
      long unit = UnitFixtures.unit(c, tenant, "Case", false);
      return new Shop(
          ham,
          SellingUnitFixtures.base(c, ham),
          SellingUnitFixtures.bigger(c, ham, unit, 24, "2400"),
          rice,
          SellingUnitFixtures.base(c, rice),
          SellingUnitFixtures.tier(c, tenant, "Gold"));
    }
  }

  private static int i(long id) {
    return Math.toIntExact(id);
  }

  private static String path(long product, long sellingUnit, long tier) {
    return "/api/products/" + product + "/selling-units/" + sellingUnit + "/tier-prices/" + tier;
  }

  static Response set(long product, long sellingUnit, long tier, String price) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body("{\"price\":" + price + "}")
        .put(path(product, sellingUnit, tier));
  }

  static Response clear(long product, long sellingUnit, long tier) {
    return given().basePath("").delete(path(product, sellingUnit, tier));
  }

  private static Response prices(long tier) {
    return given().basePath("").get("/api/price-tiers/" + tier + "/prices");
  }

  /** The tier prices of a product, as {@code "selling-unit price"}. */
  private List<String> stored(long product, long tier) throws SQLException {
    try (Connection c = source.getConnection()) {
      return SellingUnitFixtures.tierPrices(c, product).stream()
          .map(row -> row.replace(" " + tier + " ", " "))
          .toList();
    }
  }

  // TP1
  @Test
  @TestSecurity(
      user = "selling-tier-case",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-tier-case")})
  void aBiggerUnitHasATierPriceOfItsOwn()
      throws SQLException {
    Shop s = shop("selling-tier-case");
    set(s.ham(), s.crate(), s.tier(), "2200").then().statusCode(200).body("id", is((int) s.tier()));
    assertEquals(List.of(s.crate() + " 2200.00"), stored(s.ham(), s.tier()));
    set(s.ham(), s.crate(), s.tier(), "2100").then().statusCode(200);
    assertEquals(List.of(s.crate() + " 2100.00"), stored(s.ham(), s.tier()));
    clear(s.ham(), s.crate(), s.tier()).then().statusCode(204);
    clear(s.ham(), s.crate(), s.tier()).then().statusCode(204);
    assertEquals(List.of(), stored(s.ham(), s.tier()));
  }

  // TP1
  @Test
  @TestSecurity(
      user = "selling-tier-list",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-tier-list")})
  void theTiersListHasOneRowForAProductOfOneVariantWithItsBiggerUnitsInside() throws SQLException {
    Shop s = shop("selling-tier-list");
    set(s.ham(), s.pack(), s.tier(), "100").then().statusCode(200);
    set(s.ham(), s.crate(), s.tier(), "2200")
        .then()
        .statusCode(200)
        .body("products[0].sellingUnits.tierPrice", contains(2200.0f));
    prices(s.tier())
        .then()
        .statusCode(200)
        .body("products.productId", contains((int) s.ham(), (int) s.rice()))
        .body("products.variantLabel", contains("", ""))
        .body("products.sellingUnitId", contains((int) s.pack(), (int) s.kg()))
        .body("products.unit", contains("pack", "kg"))
        .body("products.basePrice", contains(120.0f, 60.0f))
        .body("products[0].tierPrice", is(100.0f))
        .body("products[1].tierPrice", nullValue())
        .body("products[0].sellingUnits.sellingUnitId", contains((int) s.crate()))
        .body("products[0].sellingUnits.unit", contains("Case"))
        .body("products[0].sellingUnits.contains", contains(24))
        .body("products[0].sellingUnits.basePrice", contains(2400.0f))
        .body("products[0].sellingUnits.tierPrice", contains(2200.0f))
        .body("products[1].sellingUnits.size()", is(0));
    clear(s.ham(), s.crate(), s.tier()).then().statusCode(204);
    prices(s.tier())
        .then()
        .statusCode(200)
        .body("products[0].tierPrice", is(100.0f))
        .body("products[0].sellingUnits[0].tierPrice", nullValue());
  }

  // Plan PI10, P2
  @Test
  @TestSecurity(
      user = "selling-tier-variants",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-tier-variants")})
  void theTiersListHasOneRowForEachVariantWithItsOwnUnitsInside() throws SQLException {
    SizeShop s;
    long small;
    long large;
    try (Connection c = source.getConnection()) {
      s = SizeShop.make(c, "selling-tier-variants");
      small = SellingUnitFixtures.sold(c, s.small(), s.crate(), 24, "2700");
      large = SellingUnitFixtures.sold(c, s.large(), s.crate(), 12, "2500");
      TestSql.execute(c, "UPDATE product_variant SET active = false WHERE id = ?", s.small());
    }
    set(s.ham(), s.largePack(), s.gold(), "200").then().statusCode(200);
    set(s.ham(), small, s.gold(), "2600").then().statusCode(200);
    prices(s.gold())
        .then()
        .statusCode(200)
        .body("products.productId[0..2]", contains(i(s.ham()), i(s.ham()), i(s.rice())))
        .body("products.productName[0..1]", contains("Hamonado", "Hamonado"))
        .body("products.variantId[0..1]", contains(i(s.small()), i(s.large())))
        .body("products.variantLabel[0..2]", contains("250 g", "500 g", ""))
        .body(
            "products.sellingUnitId[0..2]",
            contains(i(s.smallPack()), i(s.largePack()), i(s.kg())))
        .body("products.basePrice[0..1]", contains(120.0f, 220.0f))
        .body("products.tierPrice[0..1]", contains(null, 200.0f))
        .body("products[0].sellingUnits.sellingUnitId", contains(i(small)))
        .body("products[0].sellingUnits.tierPrice", contains(2600.0f))
        .body("products[1].sellingUnits.sellingUnitId", contains(i(large)))
        .body("products[1].sellingUnits.tierPrice", contains(nullValue()));
  }

  // TP1
  @Test
  @TestSecurity(
      user = "selling-tier-base",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-tier-base")})
  void aBaseUnitsTierPriceIsSetAndClearedBesideABiggerUnits() throws SQLException {
    Shop s = shop("selling-tier-base");
    set(s.ham(), s.crate(), s.tier(), "2200").then().statusCode(200);
    for (String price : List.of("100.00", "99.00")) {
      set(s.ham(), s.pack(), s.tier(), price).then().statusCode(200);
      assertEquals(
          List.of(s.crate() + " 2200.00", s.pack() + " " + price), stored(s.ham(), s.tier()));
    }
    clear(s.ham(), s.pack(), s.tier()).then().statusCode(204);
    assertEquals(List.of(s.crate() + " 2200.00"), stored(s.ham(), s.tier()));
  }

  // TP2
  @Test
  @TestSecurity(
      user = "selling-tier-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-tier-refused")})
  void aTierPriceOutOfBoundsOrOfNothingKnownIsRefusedAndNothingIsWritten() throws SQLException {
    Shop s = shop("selling-tier-refused");
    for (String price : List.of("null", "0", "-5", "1.005", "10000000000", "\"much\""))
      set(s.ham(), s.crate(), s.tier(), price)
          .then()
          .statusCode(422)
          .body("errors.keySet()", contains("price"));
    for (Response unknown :
        List.of(
            set(s.ham(), s.crate(), 9_999_999, "2200"),
            set(s.ham(), 9_999_999, s.tier(), "2200"),
            set(9_999_999, s.crate(), s.tier(), "2200"),
            clear(s.ham(), s.crate(), 9_999_999),
            clear(s.ham(), 9_999_999, s.tier()),
            clear(9_999_999, s.crate(), s.tier())))
      unknown.then().statusCode(404).body("detail", is("Not found"));
    assertEquals(List.of(), stored(s.ham(), s.tier()));
    set(s.ham(), s.crate(), s.tier(), "2200").then().statusCode(200);
  }

  // Plan PI13, A13
  @Test
  @TestSecurity(
      user = "selling-tier-unpriced",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-tier-unpriced")})
  void aUnitThatNeverHadAPriceIsOnNoTierAndTakesNoTierPrice() throws SQLException {
    RecipeShop s;
    long gold;
    try (Connection c = source.getConnection()) {
      s = RecipeShop.make(c, "selling-tier-unpriced");
      gold = SellingUnitFixtures.tier(c, s.tenant(), "Gold");
    }
    var pork = s.pork();
    prices(gold)
        .then()
        .statusCode(200)
        .body("products.productName", contains("Tocino", "Tocino", "Longganisa", "Puto"));
    set(pork.product(), pork.unit(), gold, "45")
        .then()
        .statusCode(409)
        .body("detail", is("Give this unit a price first"));
    assertEquals(List.of(), stored(pork.product(), gold));
    clear(pork.product(), pork.unit(), gold).then().statusCode(204);

    edit(pork.product(), pork.unit(), priced("50", true)).then().statusCode(200);
    set(pork.product(), pork.unit(), gold, "45")
        .then()
        .statusCode(200)
        .body("products.productName[-1]", is("Pork"))
        .body("products[-1].basePrice", is(50.0f))
        .body("products[-1].tierPrice", is(45.0f));
  }

  // Plan PI13, A41
  @Test
  @TestSecurity(
      user = "selling-tier-sack",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "selling-tier-sack")})
  void aBiggerUnitForSaleHasATierPriceUnderABaseThatNeverHadOne() throws SQLException {
    RecipeShop s;
    long gold;
    long sack;
    try (Connection c = source.getConnection()) {
      s = RecipeShop.make(c, "selling-tier-sack");
      gold = SellingUnitFixtures.tier(c, s.tenant(), "Gold");
      long unit = UnitFixtures.unit(c, s.tenant(), "Sack of 25", false);
      sack = SellingUnitFixtures.bigger(c, s.pork().product(), unit, 25, "1200");
    }
    var pork = s.pork();
    prices(gold)
        .then()
        .statusCode(200)
        .body("products.productName[-1]", is("Pork"))
        .body("products[-1].sellingUnitId", is(i(pork.unit())))
        .body("products[-1].basePrice", is(0.0f))
        .body("products[-1].tierPrice", nullValue())
        .body("products[-1].sellingUnits.sellingUnitId", contains(i(sack)))
        .body("products[-1].sellingUnits.basePrice", contains(1200.0f))
        .body("products[-1].sellingUnits.tierPrice", contains(nullValue()));
    set(pork.product(), sack, gold, "1100")
        .then()
        .statusCode(200)
        .body("products[-1].tierPrice", nullValue())
        .body("products[-1].sellingUnits.tierPrice", contains(1100.0f));
    set(pork.product(), pork.unit(), gold, "45").then().statusCode(409);
    assertEquals(List.of(sack + " 1100.00"), stored(pork.product(), gold));
    clear(pork.product(), sack, gold).then().statusCode(204);
    prices(gold)
        .then()
        .statusCode(200)
        .body("products[-1].sellingUnits.tierPrice", contains(nullValue()));
  }
}
