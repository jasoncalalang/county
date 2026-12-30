package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.is;
import static ph.com.ridgewell.county.api.RecipeApi.recipe;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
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
}
