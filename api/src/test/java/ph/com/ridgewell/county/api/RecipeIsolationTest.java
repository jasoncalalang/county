package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.RecipeApi.made;
import static ph.com.ridgewell.county.api.RecipeApi.recipe;
import static ph.com.ridgewell.county.api.RecipeApi.remove;
import static ph.com.ridgewell.county.api.RecipeApi.save;
import static ph.com.ridgewell.county.api.RecipeShop.part;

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
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Recipes and what they need across tenants (plan PI13, A30). */
@QuarkusTest
class RecipeIsolationTest {
  @Inject AgroalDataSource source;

  private RecipeShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var shop = RecipeShop.make(c, subject);
      shop.tocino(c);
      return shop;
    }
  }

  private RecipeShop another() throws SQLException {
    return shop("recipe-iso-a-" + UUID.randomUUID());
  }

  private static void notFound(Response response) {
    response.then().statusCode(404).body("detail", is("Not found"));
  }

  // A30
  @Test
  @TestSecurity(
      user = "recipe-iso-read",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-iso-read")})
  void aRecipeOfAnotherBusinessIsNotFound() throws SQLException {
    var b = shop("recipe-iso-read").shop();
    var a = another().shop();
    notFound(recipe(a.tocino(), a.small()));
    notFound(recipe(b.tocino(), a.small()));
    notFound(recipe(a.tocino(), b.small()));
    recipe(b.tocino(), b.small()).then().statusCode(200).body("yield", is(48));
  }

  /** The recipes of a business as stored, with their lines and the audit log. */
  private List<Object> stored(RecipeShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      List<Object> stored = new ArrayList<>();
      for (String table : List.of("recipe", "recipe_line", "audit_entry"))
        stored.addAll(
            TestSql.rows(
                c, "SELECT * FROM " + table + " WHERE tenant_id = ? ORDER BY id", s.tenant()));
      return stored;
    }
  }

  // A30, and the 404 of A18
  @Test
  @TestSecurity(
      user = "recipe-iso-saved",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-iso-saved")})
  void aRecipeIsNeitherOfNorFromAnotherBusiness() throws SQLException {
    var b = shop("recipe-iso-saved");
    var a = another();
    var ofA = stored(a);
    var ofB = stored(b);
    String own = made("24", part(b.pork().variant(), "5"));
    String foreign = made("24", part(b.pork().variant(), "5"), part(a.pork().variant(), "5"));
    notFound(save(a.shop().tocino(), a.shop().small(), own));
    notFound(save(a.shop().tocino(), b.shop().small(), own));
    notFound(save(b.shop().tocino(), a.shop().small(), own));
    notFound(save(b.shop().tocino(), b.shop().small(), foreign));
    assertEquals(ofA, stored(a));
    assertEquals(ofB, stored(b));
    save(b.shop().tocino(), b.shop().small(), own).then().statusCode(200);
  }

  // A30
  @Test
  @TestSecurity(
      user = "recipe-iso-removed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-iso-removed")})
  void aRecipeOfAnotherBusinessIsNotRemoved() throws SQLException {
    var b = shop("recipe-iso-removed");
    var a = another();
    var ofA = stored(a);
    var ofB = stored(b);
    notFound(remove(a.shop().tocino(), a.shop().small()));
    notFound(remove(b.shop().tocino(), a.shop().small()));
    notFound(remove(a.shop().tocino(), b.shop().small()));
    assertEquals(ofA, stored(a));
    assertEquals(ofB, stored(b));
    remove(b.shop().tocino(), b.shop().small()).then().statusCode(204);
  }

  // A30
  @Test
  @TestSecurity(
      user = "recipe-iso-day",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-iso-day")})
  void theDayHasNoRecipeOrderOrStockOfAnotherBusiness() throws SQLException {
    var b = shop("recipe-iso-day");
    var a = another();
    String date;
    try (Connection c = source.getConnection()) {
      StockShop.track(c, b.pork().variant(), "7");
      StockShop.track(c, a.pork().variant(), "500");
      for (var s : List.of(a, b))
        s.shop().order(c, "confirmed", StockShop.line(s.shop().smallCase(), "2"));
      date = TestSql.one(c, "SELECT (current_date + 1)::text AS d").get("d").toString();
    }
    given()
        .basePath("")
        .get("/api/production-run?date=" + date)
        .then()
        .statusCode(200)
        .body("lines.variantId", contains(Math.toIntExact(b.shop().small())))
        .body("lines.quantity", contains(48))
        .body(
            "ingredients.variantId",
            contains(
                Math.toIntExact(b.pork().variant()),
                Math.toIntExact(b.sugar().variant()),
                Math.toIntExact(b.casing().variant())))
        .body("ingredients.needed", contains(10, 1.5f, 50))
        .body("ingredients.onHand", contains(7, 0, 0))
        .body("ingredients.shortBy", contains(3, 1.5f, 50));
  }
}
