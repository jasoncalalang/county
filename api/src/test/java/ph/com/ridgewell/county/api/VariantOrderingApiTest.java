package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.DiscrepancyFixtures.body;
import static ph.com.ridgewell.county.api.DiscrepancyFixtures.fileAsOwner;
import static ph.com.ridgewell.county.api.DiscrepancyFixtures.fileAsReseller;
import static ph.com.ridgewell.county.api.DiscrepancyFixtures.readAsReseller;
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
import java.util.UUID;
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

  // L5
  @Test
  @TestSecurity(
      user = "variant-product-line",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-product-line")})
  void aLineThatNamesOnlyAProductIsRefusedOnTheSellingUnitItDoesNotName() throws SQLException {
    SizeShop s = shop("variant-product-line");
    String missing = "lines[0].sellingUnitId";
    String rice = "{\"productId\":" + s.rice() + ",\"quantity\":1}";
    refused(place(s.ben(), rice), missing, "must not be null");
    refused(SellingUnitQuoteApiTest.create(s.base().ben(), rice), missing, "must not be null");
    assertEquals(List.of(), lines(s));

    long order = delivered(s);
    String received = "{\"productId\":" + s.ham() + ",\"receivedQuantity\":0}";
    for (var filed :
        List.of(fileAsReseller(s.ben(), order, body(received)), fileAsOwner(order, body(received))))
      refused(filed, missing, "must not be null");
    readAsReseller(s.ben(), order).then().statusCode(404);

    // Beside a selling unit, a product is a field the API does not know, like any other.
    String kg = "{\"sellingUnitId\":" + s.kg() + ",\"productId\":" + s.ham() + ",\"quantity\":1}";
    place(s.ben(), kg).then().statusCode(201).body("lines.productId", contains(i(s.rice())));
  }

  // PV2
  @Test
  void aListedProductHasNoPriceAndEachOfItsSellingUnitsItsOwn() throws SQLException {
    SizeShop s = shop("variant-list-price");
    list(s.ben())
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
        .body("products[0].sellingUnits.price", contains(120.0f, 220.0f));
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

  // P1
  @Test
  @TestSecurity(
      user = "variant-tier",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-tier")})
  void aTierPriceOfOneVariantIsPaidForThatVariantAlone() throws SQLException {
    SizeShop s = shop("variant-tier");
    SellingUnitTierPriceApiTest.set(s.ham(), s.largePack(), s.gold(), "200")
        .then()
        .statusCode(200);
    place(s.rosa(), both(s))
        .then()
        .statusCode(201)
        .body("lines.price", contains(120.0f, 200.0f))
        .body("total", is(520.0f));
    SellingUnitQuoteApiTest.create(s.base().rosa(), both(s))
        .then()
        .statusCode(201)
        .body("lines.price", contains(120.0f, 200.0f));
    place(s.ben(), both(s))
        .then()
        .statusCode(201)
        .body("lines.price", contains(120.0f, 220.0f))
        .body("total", is(560.0f));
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

  private static final String[] LABELS = {"250 g", "500 g"};

  private String[] both(SizeShop s) {
    return new String[] {by(s.smallPack(), "1"), by(s.largePack(), "2")};
  }

  /** The labels as the order, its row in the owner's list and the reseller's page give them. */
  private void orderReads(SizeShop s, long order, String... labels) {
    given()
        .basePath("")
        .get("/api/orders/" + order)
        .then()
        .statusCode(200)
        .body("lines.variantLabel", contains(labels));
    given()
        .basePath("")
        .get("/api/orders")
        .then()
        .statusCode(200)
        .body("items.find { it.id == " + order + " }.items.variantLabel", contains(labels));
    given()
        .basePath("")
        .get("/api/order/" + s.ben() + "/orders/" + order)
        .then()
        .statusCode(200)
        .body("lines.variantLabel", contains(labels));
  }

  // L1, L2
  @Test
  @TestSecurity(
      user = "variant-line",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-line")})
  void twoVariantsOnAnOrderAreTwoLinesThatKeepTheLabelsTheyWereOrderedUnder()
      throws SQLException {
    SizeShop s = shop("variant-line");
    long order =
        place(s.ben(), both(s))
            .then()
            .statusCode(201)
            .body("lines.sellingUnitId", contains(i(s.smallPack()), i(s.largePack())))
            .body("lines.productName", contains("Hamonado", "Hamonado"))
            .body("lines.variantLabel", contains(LABELS))
            .body("lines.total", contains(120.0f, 440.0f))
            .body("total", is(560.0f))
            .extract()
            .jsonPath()
            .getLong("id");
    orderReads(s, order, LABELS);
    save(s.ham(), s.large(), variant("Half kilo", true)).then().statusCode(200);
    orderReads(s, order, LABELS);
    long rice = SellingUnitOrderingApiTest.placed(s.ben(), by(s.kg(), "1"));
    orderReads(s, rice, "");
    refused(
        place(s.ben(), by(s.smallPack(), "1"), by(s.largePack(), "1"), by(s.smallPack(), "2")),
        "lines[2].sellingUnitId",
        "This item is already on another line");
  }

  // L3
  @Test
  @TestSecurity(
      user = "variant-quote-line",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-quote-line")})
  void anAcceptedQuoteIsOrderedUnderTheLabelsItOffered() throws SQLException {
    SizeShop s = shop("variant-quote-line");
    var created = SellingUnitQuoteApiTest.create(s.base().ben(), both(s));
    created.then().statusCode(201).body("lines.variantLabel", contains(LABELS));
    long quote = created.jsonPath().getLong("id");
    given().basePath("").post("/api/quotes/" + quote + "/send").then().statusCode(200);
    save(s.ham(), s.small(), variant("Quarter", true)).then().statusCode(200);
    save(s.ham(), s.large(), variant("500 g", false)).then().statusCode(200);

    String offered = "/api/order/" + s.ben() + "/quotes/" + quote;
    given()
        .basePath("")
        .get(offered)
        .then()
        .statusCode(200)
        .body("lines.variantLabel", contains(LABELS));
    long order =
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}")
            .post(offered + "/accept")
            .then()
            .statusCode(201)
            .body("lines.variantLabel", contains(LABELS))
            .extract()
            .jsonPath()
            .getLong("id");
    orderReads(s, order, LABELS);
  }

  private long delivered(SizeShop s) throws SQLException {
    long order = SellingUnitOrderingApiTest.placed(s.ben(), both(s));
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c, "UPDATE sales_order SET status = 'delivered', delivered_at = now() WHERE id = ?", order);
    }
    return order;
  }

  // L4
  @Test
  @TestSecurity(
      user = "variant-report-line",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "variant-report-line")})
  void aDeliveryReportNamesEachVariantAsTheOrderDid() throws SQLException {
    SizeShop s = shop("variant-report-line");
    long byReseller = delivered(s);
    long byOwner = delivered(s);
    save(s.ham(), s.large(), variant("Half kilo", true)).then().statusCode(200);
    String[] received = {
      SellingUnitDiscrepancyApiTest.by(s.smallPack(), "0"),
      SellingUnitDiscrepancyApiTest.by(s.largePack(), "1")
    };
    for (Response report :
        List.of(
            fileAsReseller(
                s.ben(), byReseller, body(received)),
            fileAsOwner(byOwner, body(received))))
      report
          .then()
          .statusCode(201)
          .body("lines.sellingUnitId", contains(i(s.smallPack()), i(s.largePack())))
          .body("lines.variantLabel", contains(LABELS))
          .body("shortfallTotal", is(340.0f));
    readAsReseller(s.ben(), byOwner)
        .then()
        .statusCode(200)
        .body("lines.variantLabel", contains(LABELS));

    refused(
        fileAsOwner(
            delivered(s),
            body(
                SellingUnitDiscrepancyApiTest.by(s.smallPack(), "0.5"),
                SellingUnitDiscrepancyApiTest.by(s.largePack(), "0"))),
        "lines[0].receivedQuantity",
        "Hamonado 250 g is sold by the pack, so enter a whole number");
  }
}
