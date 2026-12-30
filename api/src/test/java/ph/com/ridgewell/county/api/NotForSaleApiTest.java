package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.RecipeApi.createNotForSale;
import static ph.com.ridgewell.county.api.RecipeApi.notForSale;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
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
}
