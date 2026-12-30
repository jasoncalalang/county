package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.by;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.change;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.save;
import static ph.com.ridgewell.county.api.RecipeShop.part;
import static ph.com.ridgewell.county.api.StockApi.opening;
import static ph.com.ridgewell.county.api.StockShop.line;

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

/** The unit of a product whose recipe, or a recipe it goes into, counts in it (plan PI13, A22). */
@QuarkusTest
class RecipeUnitChangeApiTest {
  private static final String IN_A_RECIPE =
      "Unit cannot change while a recipe makes or uses this product";

  @Inject AgroalDataSource source;

  /** The shop with a recipe for its Puto, which has no bigger unit: 10 Pack from 2 pc of Casing. */
  private RecipeShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var r = RecipeShop.make(c, subject);
      RecipeShop.recipe(c, r.shop().plain(), "10", part(r.casing().variant(), "2"));
      return r;
    }
  }

  private long unit(RecipeShop r, String code) throws SQLException {
    try (Connection c = source.getConnection()) {
      return UnitFixtures.seeded(c, r.tenant(), code);
    }
  }

  private List<Object> stored(RecipeShop r) throws SQLException {
    try (Connection c = source.getConnection()) {
      var stored = r.shop().stored(c);
      stored.addAll(
          TestSql.rows(
              c, "SELECT * FROM selling_unit WHERE tenant_id = ? ORDER BY id", r.tenant()));
      return stored;
    }
  }

  private static void conflict(Response response, String detail) {
    response.then().statusCode(409).body("detail", is(detail));
  }

  // A22
  @Test
  @TestSecurity(
      user = "recipe-unit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-unit")})
  void aProductARecipeMakesOrUsesKeepsItsUnitUntilTheRecipeIsRemoved() throws SQLException {
    var r = shop("recipe-unit");
    var s = r.shop();
    long kilo = unit(r, "kg");
    long pack = unit(r, "pack");
    long casing = r.casing().product();
    var before = stored(r);
    conflict(save(s.puto(), change("Puto Special", by(kilo), "0")), IN_A_RECIPE);
    conflict(save(casing, change("Casing", by(kilo), "0")), IN_A_RECIPE);
    assertEquals(before, stored(r));

    save(casing, change("Hog casing", by(unit(r, "pc")), "0")).then().statusCode(200);
    // What no recipe names is not held by another product's.
    save(r.pork().product(), change("Pork", by(pack), "0")).then().statusCode(200);

    RecipeApi.remove(s.puto(), s.plain()).then().statusCode(204);
    save(s.puto(), change("Puto", by(kilo), "0")).then().statusCode(200).body("unit", is("Kilo"));
    save(casing, change("Casing", by(kilo), "0")).then().statusCode(200).body("unit", is("Kilo"));
  }

  // A22
  @Test
  @TestSecurity(
      user = "recipe-unit-reasons",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-unit-reasons")})
  void theOlderReasonsAreGivenFirst() throws SQLException {
    var r = shop("recipe-unit-reasons");
    var s = r.shop();
    long piece = unit(r, "pc");
    try (Connection c = source.getConnection()) {
      r.tocino(c);
      TestSql.execute(
          c, "UPDATE product SET stock_tracked = false WHERE id = ?", r.casing().product());
    }
    conflict(
        save(s.tocino(), change("Tocino", by(piece), "0")),
        "Base unit cannot change while the product has bigger selling units");
    StockApi.start(r.casing().product(), opening(r.casing().variant(), "5", "0"))
        .then()
        .statusCode(200);
    conflict(
        save(r.casing().product(), change("Casing", by(unit(r, "kg")), "0")),
        "Unit cannot change once stock has been counted");
    try (Connection c = source.getConnection()) {
      s.order(c, "cancelled", line(s.putoPack(), "1"));
    }
    conflict(save(s.puto(), change("Puto", by(piece), "0")), "Unit cannot change after ordering");
  }
}
