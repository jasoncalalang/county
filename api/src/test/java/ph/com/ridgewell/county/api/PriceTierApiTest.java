package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.*;
import static ph.com.ridgewell.county.api.CatalogFixtures.baseOf;
import static ph.com.ridgewell.county.api.CatalogFixtures.basePath;
import static ph.com.ridgewell.county.api.CatalogFixtures.inUnit;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Per-reseller price tiers (Beyond-v1, from the Itemcount reference). A reseller assigned to a tier
 * sees and is charged the tier's per-product price; everyone else keeps the base price. Captured
 * prices stay immutable after placement (ADR 0012).
 */
@QuarkusTest
class PriceTierApiTest {
  @Inject AgroalDataSource source;

  private static void bigEquals(String expected, String actual) {
    assertEquals(0, new BigDecimal(expected).compareTo(new BigDecimal(actual)), actual);
  }

  private String token(int resellerId, String name, String mobile) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"" + name + "\",\"mobile\":\"" + mobile + "\"}")
        .post("/api/resellers")
        .then()
        .statusCode(201)
        .extract()
        .jsonPath()
        .getString("token");
  }

  private String catalogPrice(String token, int product) {
    return given()
        .basePath("")
        .get("/api/order/" + token)
        .then()
        .statusCode(200)
        .extract()
        .jsonPath()
        .getString("products.find{it.id==" + product + "}.sellingUnits[0].price");
  }

  private io.restassured.path.json.JsonPath place(String token, int product, int qty, String key) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(
            "{\"lines\":[{"
                + baseOf(product)
                + ",\"quantity\":"
                + qty
                + "}],\"idempotencyKey\":\""
                + key
                + "\"}")
        .post("/api/order/" + token + "/orders")
        .then()
        .statusCode(201)
        .extract()
        .jsonPath();
  }

  @Test
  @TestSecurity(
      user = "tier-owner",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "tier-owner")})
  void tierPriceIsChargedToAssignedResellerOnlyAndStaysImmutableAfterPlacement() {
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Nena\",\"cutoff\":\"16:00\",\"deliveryDays\":[1,2,3,4,5,6,7]}")
        .post("/api/tenants")
        .then()
        .statusCode(201);
    int product =
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"name\":\"Hamonado\"," + inUnit("pack") + ",\"price\":120}")
            .post("/api/products")
            .then()
            .statusCode(201)
            .extract()
            .path("id");

    // A new tier is created active and listed.
    int tier =
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"name\":\"Wholesale A\"}")
            .post("/api/price-tiers")
            .then()
            .statusCode(201)
            .body("name", org.hamcrest.Matchers.is("Wholesale A"))
            .body("active", org.hamcrest.Matchers.is(true))
            .extract()
            .path("id");
    given()
        .basePath("")
        .get("/api/price-tiers")
        .then()
        .statusCode(200)
        .body("id", org.hamcrest.Matchers.hasItem(tier));

    // Set the tier price below the base price.
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"price\":100}")
        .put(basePath(product) + "/tier-prices/" + tier)
        .then()
        .statusCode(200);
    var prices =
        given()
            .basePath("")
            .get("/api/price-tiers/" + tier + "/prices")
            .then()
            .statusCode(200)
            .extract()
            .jsonPath();
    bigEquals("120.00", prices.getString("products.find{it.productId==" + product + "}.basePrice"));
    bigEquals("100.00", prices.getString("products.find{it.productId==" + product + "}.tierPrice"));

    String rosa = token(0, "Rosa", "09171234567");
    String ben = token(0, "Ben", "09171234568");

    // Assign only Rosa to the tier.
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"priceTierId\":" + tier + "}")
        .put("/api/resellers/" + rosaId(rosa) + "/price-tier")
        .then()
        .statusCode(200)
        .body("priceTierId", org.hamcrest.Matchers.is(tier));

    // Rosa sees the tier price; Ben keeps the base price.
    bigEquals("100.00", catalogPrice(rosa, product));
    bigEquals("120.00", catalogPrice(ben, product));

    // Placement captures each reseller's effective price.
    var rosaOrder = place(rosa, product, 2, UUID.randomUUID().toString());
    bigEquals("100.00", rosaOrder.getString("lines[0].price"));
    bigEquals("200.00", rosaOrder.getString("total"));
    long rosaOrderId = rosaOrder.getLong("id");
    var benOrder = place(ben, product, 1, UUID.randomUUID().toString());
    bigEquals("120.00", benOrder.getString("lines[0].price"));

    // Change the tier price. Rosa's already-placed order is untouched (ADR 0012);
    // a new order gets the new price.
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"price\":90}")
        .put(basePath(product) + "/tier-prices/" + tier)
        .then()
        .statusCode(200);
    bigEquals(
        "100.00",
        given()
            .basePath("")
            .get("/api/order/" + rosa + "/orders/" + rosaOrderId)
            .then()
            .statusCode(200)
            .extract()
            .jsonPath()
            .getString("lines[0].price"));
    bigEquals("90.00", catalogPrice(rosa, product));
    bigEquals("90.00", place(rosa, product, 1, UUID.randomUUID().toString()).getString("lines[0].price"));

    // Clearing the override reverts Rosa to the base price.
    given()
        .basePath("")
        .delete(basePath(product) + "/tier-prices/" + tier)
        .then()
        .statusCode(204);
    bigEquals("120.00", catalogPrice(rosa, product));
    // A tiered reseller is also charged the base price at placement when the tier has no row.
    var fallback = place(rosa, product, 1, UUID.randomUUID().toString());
    bigEquals("120.00", fallback.getString("lines[0].price"));
    bigEquals("120.00", fallback.getString("total"));

    // Clearing Rosa's tier assignment also reverts her to the base price.
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"priceTierId\":null}")
        .put("/api/resellers/" + rosaId(rosa) + "/price-tier")
        .then()
        .statusCode(200)
        .body("priceTierId", org.hamcrest.Matchers.nullValue());
    bigEquals("120.00", catalogPrice(rosa, product));
  }

  @Test
  @TestSecurity(
      user = "tier-mixed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "tier-mixed")})
  void tieredResellerPaysTierPriceOnlyForProductsThatHaveOne() {
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Nena\",\"cutoff\":\"16:00\",\"deliveryDays\":[1,2,3,4,5,6,7]}")
        .post("/api/tenants")
        .then()
        .statusCode(201);
    int priced = newProduct("Hamonado", 120);
    int unpriced = newProduct("Longganisa", 80);
    int tier =
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"name\":\"Wholesale\"}")
            .post("/api/price-tiers")
            .then()
            .statusCode(201)
            .extract()
            .path("id");
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"price\":100}")
        .put(basePath(priced) + "/tier-prices/" + tier)
        .then()
        .statusCode(200);
    String rosa = token(0, "Rosa", "09171234567");
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"priceTierId\":" + tier + "}")
        .put("/api/resellers/" + rosaId(rosa) + "/price-tier")
        .then()
        .statusCode(200);

    var order =
        given()
            .basePath("")
            .contentType("application/json")
            .body(
                "{\"lines\":[{"
                    + baseOf(priced)
                    + ",\"quantity\":2},{"
                    + baseOf(unpriced)
                    + ",\"quantity\":3}],\"idempotencyKey\":\""
                    + UUID.randomUUID()
                    + "\"}")
            .post("/api/order/" + rosa + "/orders")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath();
    bigEquals("100.00", order.getString("lines.find{it.productId==" + priced + "}.price"));
    bigEquals("80.00", order.getString("lines.find{it.productId==" + unpriced + "}.price"));
    bigEquals("440.00", order.getString("total"));
  }

  private int newProduct(String name, int price) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"" + name + "\"," + inUnit("pack") + ",\"price\":" + price + "}")
        .post("/api/products")
        .then()
        .statusCode(201)
        .extract()
        .path("id");
  }

  // The reseller id is not exposed on the token page; look it up from the owner's list by token.
  private int rosaId(String token) {
    return given()
        .basePath("")
        .get("/api/resellers")
        .then()
        .statusCode(200)
        .extract()
        .jsonPath()
        .getInt("items.find{it.token=='" + token + "'}.id");
  }

  @Test
  @TestSecurity(
      user = "tier-validation",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "tier-validation")})
  void tierPricesAndNamesAreValidated() {
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Nena\",\"cutoff\":\"16:00\",\"deliveryDays\":[1,2,3,4,5,6,7]}")
        .post("/api/tenants")
        .then()
        .statusCode(201);
    int product =
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"name\":\"Hamonado\"," + inUnit("pack") + ",\"price\":120}")
            .post("/api/products")
            .then()
            .statusCode(201)
            .extract()
            .path("id");
    int tier =
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"name\":\"Wholesale\"}")
            .post("/api/price-tiers")
            .then()
            .statusCode(201)
            .extract()
            .path("id");
    // A blank tier name is rejected.
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"\"}")
        .post("/api/price-tiers")
        .then()
        .statusCode(422);
    // Non-positive and sub-centavo tier prices are rejected.
    for (String price : new String[] {"0", "-1", "0.001"})
      given()
          .basePath("")
          .contentType("application/json")
          .body("{\"price\":" + price + "}")
          .put(basePath(product) + "/tier-prices/" + tier)
          .then()
          .statusCode(422);
    // A duplicate active tier name collides, on create and on rename.
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Wholesale\"}")
        .post("/api/price-tiers")
        .then()
        .statusCode(409);
    int other =
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"name\":\"Retail\"}")
            .post("/api/price-tiers")
            .then()
            .statusCode(201)
            .extract()
            .path("id");
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"wholesale\"}")
        .put("/api/price-tiers/" + other)
        .then()
        .statusCode(409);
    // A tier id must be positive.
    String reseller = token(0, "Rosa", "09171234567");
    for (String id : new String[] {"0", "-1"})
      given()
          .basePath("")
          .contentType("application/json")
          .body("{\"priceTierId\":" + id + "}")
          .put("/api/resellers/" + rosaId(reseller) + "/price-tier")
          .then()
          .statusCode(422);
  }

  @Test
  @TestSecurity(
      user = "tier-retirement",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "tier-retirement")})
  void deactivatedTierCannotBeAssignedButKeepsPricingResellersAlreadyOnIt() {
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Nena\",\"cutoff\":\"16:00\",\"deliveryDays\":[1,2,3,4,5,6,7]}")
        .post("/api/tenants")
        .then()
        .statusCode(201);
    int product =
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"name\":\"Hamonado\"," + inUnit("pack") + ",\"price\":120}")
            .post("/api/products")
            .then()
            .statusCode(201)
            .extract()
            .path("id");
    int tier =
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"name\":\"Wholesale\"}")
            .post("/api/price-tiers")
            .then()
            .statusCode(201)
            .extract()
            .path("id");
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"price\":100}")
        .put(basePath(product) + "/tier-prices/" + tier)
        .then()
        .statusCode(200);
    String rosa = token(0, "Rosa", "09171234567");
    String ben = token(0, "Ben", "09171234568");
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"priceTierId\":" + tier + "}")
        .put("/api/resellers/" + rosaId(rosa) + "/price-tier")
        .then()
        .statusCode(200);

    // Rename and deactivate in one edit; the tier lists after the active ones.
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Wholesale 2026\",\"active\":false}")
        .put("/api/price-tiers/" + tier)
        .then()
        .statusCode(200)
        .body("name", org.hamcrest.Matchers.is("Wholesale 2026"))
        .body("active", org.hamcrest.Matchers.is(false));
    int replacement =
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"name\":\"Wholesale 2026\"}")
            .post("/api/price-tiers")
            .then()
            .statusCode(201)
            .extract()
            .path("id");
    given()
        .basePath("")
        .get("/api/price-tiers")
        .then()
        .statusCode(200)
        .body("id", org.hamcrest.Matchers.contains(replacement, tier));

    // An inactive tier cannot be assigned.
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"priceTierId\":" + tier + "}")
        .put("/api/resellers/" + rosaId(ben) + "/price-tier")
        .then()
        .statusCode(422);

    // A reseller already on it keeps its prices until reassigned.
    bigEquals("100.00", catalogPrice(rosa, product));
    bigEquals(
        "100.00",
        place(rosa, product, 1, UUID.randomUUID().toString()).getString("lines[0].price"));
    bigEquals("120.00", catalogPrice(ben, product));

    // It cannot be reactivated under a name an active tier now holds.
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Wholesale 2026\",\"active\":true}")
        .put("/api/price-tiers/" + tier)
        .then()
        .statusCode(409);
  }

  // T1: with several variants no one price could be the product's (plan PI10, decision 17).
  @Test
  @TestSecurity(
      user = "tier-of-product",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "tier-of-product")})
  void aTierPriceIsOfASellingUnitAndNeverOfAProductAsAWhole() throws SQLException {
    try (Connection c = source.getConnection()) {
      SizeShop s = SizeShop.make(c, "tier-of-product");
      for (long product : new long[] {s.rice(), s.ham()}) {
        long base = SellingUnitFixtures.base(c, product);
        SellingUnitFixtures.tierPrice(c, s.tenant(), base, s.gold(), "77");
        String ofProduct = "/api/products/" + product + "/tier-prices/" + s.gold();
        given()
            .basePath("")
            .contentType("application/json")
            .body("{\"price\":55}")
            .put(ofProduct)
            .then()
            .statusCode(404);
        given().basePath("").delete(ofProduct).then().statusCode(404);
        assertEquals(
            List.of(base + " " + s.gold() + " 77.00"), SellingUnitFixtures.tierPrices(c, product));
      }
      assertEquals(List.of(), AuditRows.entries(c, s.tenant()));
      given()
          .basePath("")
          .contentType("application/json")
          .body("{\"price\":55}")
          .put(basePath(s.ham()) + "/tier-prices/" + s.gold())
          .then()
          .statusCode(200);
    }
  }
}
