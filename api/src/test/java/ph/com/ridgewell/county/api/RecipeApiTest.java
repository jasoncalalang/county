package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static ph.com.ridgewell.county.api.RecipeApi.recipe;
import static ph.com.ridgewell.county.api.RecipeShop.part;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;

/** What a variant is made of (plan PI13, A16 to A20). */
@QuarkusTest
class RecipeApiTest {
  @Inject AgroalDataSource source;

  private RecipeShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return RecipeShop.make(c, subject);
    }
  }

  private static int i(long id) {
    return Math.toIntExact(id);
  }

  // A16
  @Test
  @TestSecurity(
      user = "recipe-none",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-none")})
  void aVariantWithoutARecipeSaysWhatItIsAndThatNothingGoesIn() throws SQLException {
    var s = shop("recipe-none").shop();
    recipe(s.tocino(), s.small())
        .then()
        .statusCode(200)
        .body(
            "keySet()",
            containsInAnyOrder(
                "productId",
                "variantId",
                "productName",
                "variantLabel",
                "unitName",
                "fractional",
                "yield",
                "lines"))
        .body("productId", is(i(s.tocino())))
        .body("variantId", is(i(s.small())))
        .body("productName", is("Tocino"))
        .body("variantLabel", is("250 g"))
        .body("unitName", is("Pack"))
        .body("fractional", is(false))
        .body("yield", nullValue())
        .body("lines.size()", is(0));
    recipe(s.longganisa(), s.loose())
        .then()
        .statusCode(200)
        .body("unitName", is("Kilo"))
        .body("fractional", is(true));
  }

  // A16
  @Test
  @TestSecurity(
      user = "recipe-unknown",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-unknown")})
  void theRecipeOfNothingKnownIsNotFound() throws SQLException {
    var s = shop("recipe-unknown").shop();
    for (var unknown :
        new long[][] {
          {Long.MAX_VALUE, s.small()},
          {s.tocino(), Long.MAX_VALUE},
          {s.puto(), s.small()},
          {s.tocino(), s.plain()}
        })
      recipe(unknown[0], unknown[1]).then().statusCode(404).body("detail", is("Not found"));
    recipe(s.tocino(), s.small()).then().statusCode(200);
  }

  // A17, the reading of it
  @Test
  @TestSecurity(
      user = "recipe-read",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-read")})
  void aRecipeIsReadByIngredientWithTheNamesOfToday() throws SQLException {
    var r = shop("recipe-read");
    var s = r.shop();
    try (Connection c = source.getConnection()) {
      RecipeShop.recipe(
          c,
          s.small(),
          "48",
          part(r.casing().variant(), "50"),
          part(r.sugar().variant(), "1.5"),
          part(s.large(), "2"),
          part(r.pork().variant(), "10"));
      TestSql.execute(
          c, "UPDATE product SET name = 'Pork belly' WHERE id = ?", r.pork().product());
      TestSql.execute(c, "UPDATE product_variant SET active = false WHERE id = ?", s.large());
      TestSql.execute(c, "UPDATE product SET active = false WHERE id = ?", r.sugar().product());
    }
    recipe(s.tocino(), s.small())
        .then()
        .statusCode(200)
        .body("yield", is(48))
        .body(
            "lines.ingredientVariantId",
            contains(
                i(s.large()),
                i(r.pork().variant()),
                i(r.sugar().variant()),
                i(r.casing().variant())))
        .body(
            "lines.productId",
            contains(
                i(s.tocino()),
                i(r.pork().product()),
                i(r.sugar().product()),
                i(r.casing().product())))
        .body("lines.productName", contains("Tocino", "Pork belly", "Sugar", "Casing"))
        .body("lines.variantLabel", contains("500 g", "", "", ""))
        .body("lines.unitName", contains("Pack", "Kilo", "Kilo", "pc"))
        .body("lines.fractional", contains(false, true, true, false))
        .body("lines.quantity", contains(2, 10, 1.5f, 50))
        .body("lines.active", contains(false, true, false, true));
    recipe(s.tocino(), s.large()).then().statusCode(200).body("yield", nullValue());
  }
}
