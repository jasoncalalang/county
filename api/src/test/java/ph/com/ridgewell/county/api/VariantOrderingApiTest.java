package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.SellingUnitCatalogApiTest.list;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.by;
import static ph.com.ridgewell.county.api.SellingUnitOrderingApiTest.place;
import static ph.com.ridgewell.county.api.VariantApiTest.save;
import static ph.com.ridgewell.county.api.VariantApiTest.variant;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What a reseller may order of a product's variants, and what a line keeps (plan PI10, V6 to L5). */
@QuarkusTest
class VariantOrderingApiTest {
  @Inject AgroalDataSource source;

  private SizeShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return SizeShop.make(c, subject);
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
        .body("errors", is(Map.of(field, message)));
  }

  /** The lines of the business's orders and quotes. */
  private List<Object> lines(SizeShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      List<Object> lines = new ArrayList<>();
      for (String table : List.of("order_line", "quote_line"))
        lines.addAll(TestSql.rows(c, "SELECT id FROM " + table + " WHERE tenant_id = ?", s.tenant()));
      return lines;
    }
  }

  // V6
  @Test
  @TestSecurity(
      user = "variant-retired-order",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-retired-order")})
  void aRetiredVariantIsNeitherListedNorOrderedNorQuotedUntilItIsRestored() throws SQLException {
    SizeShop s = shop("variant-retired-order");
    String[] both = {by(s.smallPack(), "1"), by(s.largePack(), "2")};
    list(s.ben()).body("products[0].sellingUnits.id", contains(i(s.smallPack()), i(s.largePack())));

    save(s.ham(), s.large(), variant("500 g", false)).then().statusCode(200);
    list(s.ben()).body("products[0].sellingUnits.id", contains(i(s.smallPack())));
    String gone = "Hamonado 500 g is no longer available";
    refused(place(s.ben(), both), "lines[1].sellingUnitId", gone);
    refused(
        SellingUnitQuoteApiTest.create(s.base().ben(), both), "lines[1].sellingUnitId", gone);
    assertEquals(List.of(), lines(s));

    save(s.ham(), s.large(), variant("500 g", true)).then().statusCode(200);
    list(s.ben()).body("products[0].sellingUnits.id", contains(i(s.smallPack()), i(s.largePack())));
    place(s.ben(), both).then().statusCode(201);
    SellingUnitQuoteApiTest.create(s.base().ben(), both).then().statusCode(201);
  }

  // V7
  @Test
  @TestSecurity(
      user = "variant-last-retired",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-last-retired")})
  void aProductWhoseLastActiveVariantIsRetiredLeavesThePriceList() throws SQLException {
    SizeShop s = shop("variant-last-retired");
    list(s.ben()).body("products.id", contains(i(s.ham()), i(s.rice())));
    save(s.ham(), s.small(), variant("250 g", false)).then().statusCode(200);
    save(s.ham(), s.large(), variant("500 g", false)).then().statusCode(200);
    list(s.ben()).body("products.id", contains(i(s.rice())));
  }

  // S4
  @Test
  void aResellersPriceListHoldsOnlyWhatMayBeOrderedAtTheirOwnPrices() throws SQLException {
    SizeShop s = shop("variant-list");
    try (Connection c = source.getConnection()) {
      long third = CatalogFixtures.variant(c, s.ham(), "1 kg", "430");
      TestSql.execute(c, "UPDATE product_variant SET active = false WHERE id = ?", third);
      SellingUnitFixtures.retire(
          c, SellingUnitFixtures.sold(c, s.small(), s.crate(), 24, "2700"));
      SellingUnitFixtures.sold(c, s.large(), s.crate(), 12, "2500");
      SellingUnitFixtures.tierPrice(c, s.tenant(), s.largePack(), s.gold(), "200");
      long silver = SellingUnitFixtures.tier(c, s.tenant(), "Silver");
      for (long each : new long[] {s.smallPack(), s.largePack()})
        SellingUnitFixtures.tierPrice(c, s.tenant(), each, silver, "1");
    }
    for (String token : new String[] {s.rosa(), s.ben()})
      list(token)
          .body(
              "products[0].sellingUnits.variantId",
              contains(i(s.small()), i(s.large()), i(s.large())))
          .body("products[0].sellingUnits.variantLabel", contains("250 g", "500 g", "500 g"))
          .body("products[0].sellingUnits.unit", contains("pack", "pack", "Case"))
          .body("products[1].sellingUnits.variantLabel", contains(""));
    list(s.rosa())
        .body("products[0].sellingUnits.price", contains(120.0f, 200.0f, 2500.0f));
    list(s.ben()).body("products[0].sellingUnits.price", contains(120.0f, 220.0f, 2500.0f));
  }

  // V6: a line that is refused says which variant it is of.
  @Test
  void aRefusalNamesTheVariantOfItsLine() throws SQLException {
    SizeShop s = shop("variant-named");
    refused(
        place(s.ben(), by(s.largePack(), "1.5")),
        "lines[0].quantity",
        "Hamonado 500 g is sold by the pack, so enter a whole number");
    long big;
    try (Connection c = source.getConnection()) {
      big = SellingUnitFixtures.sold(c, s.large(), s.crate(), 12, "2500");
      SellingUnitFixtures.retire(c, big);
    }
    refused(
        place(s.ben(), by(big, "1")),
        "lines[0].sellingUnitId",
        "Hamonado 500 g by the Case is no longer available");
  }
}
