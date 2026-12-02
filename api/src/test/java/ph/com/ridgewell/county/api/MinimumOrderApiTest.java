package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import io.restassured.response.ValidatableResponse;
import org.junit.jupiter.api.Test;

/**
 * PD9: a product's minimum order applies per reseller per delivery date. The owner sets it on the
 * product; 0 means none.
 */
@QuarkusTest
class MinimumOrderApiTest {
  private static void business() {
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Nena\",\"cutoff\":\"16:00\",\"deliveryDays\":[1,2,3,4,5,6,7]}")
        .post("/api/tenants")
        .then()
        .statusCode(201);
  }

  /** The JSON of a product; {@code minimum} is the raw JSON value, or null to leave it out. */
  private static String productBody(String name, String unit, String minimum) {
    return "{\"name\":\""
        + name
        + "\",\"unit\":\""
        + unit
        + "\",\"price\":120"
        + (minimum == null ? "" : ",\"minOrderQuantity\":" + minimum)
        + "}";
  }

  private static Response create(String name, String unit, String minimum) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(productBody(name, unit, minimum))
        .post("/api/products");
  }

  private static long created(String name, String unit, String minimum) {
    return create(name, unit, minimum).then().statusCode(201).extract().jsonPath().getLong("id");
  }

  private static Response update(long id, String name, String unit, String minimum) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(productBody(name, unit, minimum))
        .put("/api/products/" + id);
  }

  private static ValidatableResponse refused(Response response, String field) {
    return response
        .then()
        .statusCode(422)
        .contentType("application/problem+json")
        .body("errors", hasKey(field));
  }

  @Test
  @TestSecurity(user = "minimum-crud", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-crud")})
  void aMinimumIsSetOnCreateAndOnUpdateAndListed() {
    business();
    create("Tocino", "kg", "5").then().statusCode(201).body("minOrderQuantity", is(5));
    long rice = created("Rice", "pack", null);
    update(rice, "Rice", "pack", "12").then().statusCode(200).body("minOrderQuantity", is(12));
    long ham = created("Ham", "kg", "2.5");
    update(ham, "Ham", "kg", "0.001").then().statusCode(200).body("minOrderQuantity", is(0.001f));

    var products =
        given().basePath("").get("/api/products").then().statusCode(200).extract().jsonPath();
    org.junit.jupiter.api.Assertions.assertEquals(
        5, products.getInt("find { it.name == 'Tocino' }.minOrderQuantity"));
    org.junit.jupiter.api.Assertions.assertEquals(
        12, products.getInt("find { it.name == 'Rice' }.minOrderQuantity"));
    org.junit.jupiter.api.Assertions.assertEquals(
        0.001f, products.getFloat("find { it.name == 'Ham' }.minOrderQuantity"));
  }

  @Test
  @TestSecurity(user = "minimum-default", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-default")})
  void aProductCreatedWithoutAMinimumHasNone() {
    business();
    create("Rice", "kg", null).then().statusCode(201).body("minOrderQuantity", is(0));
    create("Salt", "kg", "null").then().statusCode(201).body("minOrderQuantity", is(0));
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .statusCode(200)
        .body("minOrderQuantity", everyItem(is(0)));
  }

  @Test
  @TestSecurity(user = "minimum-negative", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-negative")})
  void aNegativeMinimumIsRefusedOnTheField() {
    business();
    refused(create("Rice", "kg", "-1"), "minOrderQuantity");
    long id = created("Salt", "kg", "3");
    refused(update(id, "Salt", "kg", "-0.001"), "minOrderQuantity");
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .body("find { it.name == 'Salt' }.minOrderQuantity", is(3))
        .body("size()", is(1));
  }

  @Test
  @TestSecurity(user = "minimum-bounds", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-bounds")})
  void aMinimumAboveTheCeilingOrWithAFourthDecimalIsRefused() {
    business();
    for (String minimum : new String[] {"10000", "1.2345", "9999.001"})
      refused(create("Rice", "kg", minimum), "minOrderQuantity");
    created("Rice", "kg", "9999");
  }

  @Test
  @TestSecurity(user = "minimum-unit", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-unit")})
  void onlyAKgProductTakesAFractionalMinimum() {
    business();
    refused(create("Ham", "pack", "2.5"), "minOrderQuantity");
    refused(create("Egg", "pc", "0.5"), "minOrderQuantity");
    long rice = created("Rice", "kg", "2.5");
    // A whole minimum is fine on a pack, and "5.0" is whole.
    create("Ham", "pack", "5.0").then().statusCode(201).body("minOrderQuantity", is(5));

    // Only the unit changed: the stored 2.5 is not a whole number of pieces.
    refused(update(rice, "Rice", "pc", null), "minOrderQuantity");
    refused(update(rice, "Rice", "pack", "2.5"), "minOrderQuantity");
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .body("find { it.name == 'Rice' }.unit", is("kg"))
        .body("find { it.name == 'Rice' }.minOrderQuantity", is(2.5f));
  }

  @Test
  @TestSecurity(user = "minimum-text", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-text")})
  void aMinimumThatIsNotANumberIsRefusedOnTheField() {
    business();
    refused(create("Rice", "kg", "\"five\""), "minOrderQuantity");
    refused(create("Rice", "kg", "true"), "minOrderQuantity");
  }

  @Test
  @TestSecurity(user = "minimum-keep", roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "minimum-keep")})
  void anOlderDashboardsSaveKeepsTheMinimumAndZeroClearsIt() {
    business();
    long id = created("Tocino", "kg", "5");
    update(id, "Tocino", "kg", null).then().statusCode(200).body("minOrderQuantity", is(5));
    update(id, "Tocino", "kg", "null").then().statusCode(200).body("minOrderQuantity", is(5));
    update(id, "Tocino ng Bayan", "kg", null)
        .then()
        .statusCode(200)
        .body("name", is("Tocino ng Bayan"))
        .body("minOrderQuantity", is(5));
    update(id, "Tocino ng Bayan", "kg", "0").then().statusCode(200).body("minOrderQuantity", is(0));
    given()
        .basePath("")
        .get("/api/products")
        .then()
        .body("[0].minOrderQuantity", is(0));
  }
}
