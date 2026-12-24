package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.ValidatableResponse;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;

/** The units a reseller may order each product by (plan PI9, K1 and K2). */
@QuarkusTest
class SellingUnitCatalogApiTest {
  @Inject AgroalDataSource source;

  static ValidatableResponse list(String token) {
    return given().basePath("").get("/api/order/" + token).then().statusCode(200);
  }

  private static int i(long id) {
    return (int) id;
  }

  // K1
  @Test
  void eachProductListsWhatItIsSoldByBaseUnitFirstAtTheResellersOwnPriceForEach()
      throws SQLException {
    CaseShop s;
    long box;
    try (Connection c = source.getConnection()) {
      s = CaseShop.make(c, "selling-list");
      box = UnitFixtures.unit(c, s.tenant(), "Box", false);
      box = SellingUnitFixtures.bigger(c, s.ham(), box, 6, "700");
      SellingUnitFixtures.tierPrice(c, s.tenant(), s.pack(), s.gold(), "100");
    }
    list(s.ben())
        .body("products.id", contains(i(s.ham()), i(s.rice())))
        .body("products[0].price", is(120.0f))
        .body("products[0].unit", is("pack"))
        .body(
            "products[0].sellingUnits[0].keySet()",
            containsInAnyOrder(
                "id", "variantId", "variantLabel", "unit", "fractional", "contains", "price"))
        .body("products[0].sellingUnits.id", contains(i(s.pack()), i(s.crate()), i(box)))
        .body("products[0].sellingUnits.unit", contains("pack", "Case", "Box"))
        .body("products[0].sellingUnits.fractional", contains(false, false, false))
        .body("products[0].sellingUnits.contains", contains(1, 24, 6))
        .body("products[0].sellingUnits.price", contains(120.0f, 2400.0f, 700.0f))
        .body("products[1].sellingUnits.id", contains(i(s.kg())))
        .body("products[1].sellingUnits.fractional", contains(true));
    // The tier's price for the pack says nothing about the Case, which is never 24 of it.
    list(s.rosa())
        .body("products[0].price", is(100.0f))
        .body("products[0].sellingUnits.price", contains(100.0f, 2400.0f, 700.0f));
    try (Connection c = source.getConnection()) {
      SellingUnitFixtures.tierPrice(c, s.tenant(), s.crate(), s.gold(), "2200");
    }
    list(s.rosa()).body("products[0].sellingUnits.price", contains(100.0f, 2200.0f, 700.0f));
  }

  // K2
  @Test
  void aRetiredUnitIsNotListedNorAProductWithNoneLeftNorAnotherTiersPrice() throws SQLException {
    CaseShop s;
    try (Connection c = source.getConnection()) {
      s = CaseShop.make(c, "selling-retired-list");
      long silver = SellingUnitFixtures.tier(c, s.tenant(), "Silver");
      SellingUnitFixtures.tierPrice(c, s.tenant(), s.crate(), silver, "1");
      SellingUnitFixtures.tierPrice(c, s.tenant(), s.pack(), silver, "1");
    }
    for (String token : new String[] {s.rosa(), s.ben()})
      list(token).body("products[0].sellingUnits.price", contains(120.0f, 2400.0f));
    try (Connection c = source.getConnection()) {
      SellingUnitFixtures.retire(c, s.pack());
    }
    // Sold by the Case alone; its minimum is still in packs.
    list(s.ben())
        .body("products[0].unit", is("pack"))
        .body("products[0].sellingUnits.unit", contains("Case"));
    try (Connection c = source.getConnection()) {
      SellingUnitFixtures.retire(c, s.crate());
    }
    list(s.ben())
        .body("products.id", contains(i(s.rice())))
        .body("products.findAll { it.id == " + s.ham() + " }", empty());
  }
}
