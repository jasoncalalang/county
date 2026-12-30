package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Recipes as stored (plan PI13, A5): what the database holds and refuses. */
@QuarkusTest
class RecipeSchemaTest {
  @Inject AgroalDataSource source;

  @BeforeEach
  void theSchemaHasRecipes() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestSql.requireTable(c, "recipe");
      TestSql.requireTable(c, "recipe_line");
    }
  }

  private static final String RECIPE =
      "INSERT INTO recipe(tenant_id,variant_id,yield) VALUES (?,?,?::numeric)";

  private static final String LINE =
      "INSERT INTO recipe_line(tenant_id,recipe_id,made_variant_id,ingredient_variant_id,quantity)"
          + " VALUES (?,?,?,?,?::numeric)";

  private static final String LINE_OF_ANOTHER =
      "recipe_line_tenant_id_recipe_id_made_variant_id_fkey";

  private static void refused(Connection c, String rule, String sql, Object... args) {
    var refusal = assertThrows(SQLException.class, () -> TestSql.execute(c, sql, args), sql);
    assertTrue(refusal.getMessage().contains(rule), "refused by another rule: " + refusal);
  }

  private static StockShop shop(Connection c) throws SQLException {
    return StockShop.make(c, "recipe-schema-" + UUID.randomUUID());
  }

  /** The recipe of the shop's small variant, which makes 48; its id. */
  private static long recipe(Connection c, StockShop s) throws SQLException {
    return TestSql.id(TestSql.one(c, RECIPE + " RETURNING id", s.tenant(), s.small(), "48"));
  }

  @Test
  void aVariantHasOneRecipeWhichMakesSomething() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      refused(c, "recipe_yield_check", RECIPE, s.tenant(), s.small(), "0");
      refused(c, "recipe_yield_check", RECIPE, s.tenant(), s.small(), "-1");
      recipe(c, s);
      refused(c, "recipe_one_per_variant", RECIPE, s.tenant(), s.small(), "24");
      assertEquals(1, TestSql.execute(c, RECIPE, s.tenant(), s.large(), "9999999.999"));
    }
  }

  @Test
  void aRecipeNamesAnIngredientOnceAndSomeOfIt() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long id = recipe(c, s);
      refused(
          c, "recipe_line_quantity_check", LINE, s.tenant(), id, s.small(), s.loose(), "0");
      assertEquals(1, TestSql.execute(c, LINE, s.tenant(), id, s.small(), s.loose(), "0.001"));
      refused(
          c, "recipe_line_ingredient_once", LINE, s.tenant(), id, s.small(), s.loose(), "2");
      assertEquals(1, TestSql.execute(c, LINE, s.tenant(), id, s.small(), s.plain(), "2"));
    }
  }

  @Test
  void nothingIsMadeOfItselfAndALineIsOfItsRecipesVariant() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = shop(c);
      long id = recipe(c, s);
      refused(
          c, "recipe_line_not_of_itself", LINE, s.tenant(), id, s.small(), s.small(), "1");
      refused(c, LINE_OF_ANOTHER, LINE, s.tenant(), id, s.large(), s.loose(), "1");
      refused(c, LINE_OF_ANOTHER, LINE, s.tenant(), id, s.large(), s.small(), "1");
    }
  }

  @Test
  void aRecipeAndItsIngredientsAreOfItsOwnBusiness() throws SQLException {
    try (Connection c = source.getConnection()) {
      var a = shop(c);
      var b = shop(c);
      refused(
          c, "recipe_tenant_id_variant_id_fkey", RECIPE, a.tenant(), b.small(), "48");
      long ofA = recipe(c, a);
      refused(
          c,
          "recipe_line_tenant_id_ingredient_variant_id_fkey",
          LINE, a.tenant(), ofA, a.small(), b.loose(), "1");
      refused(c, LINE_OF_ANOTHER, LINE, b.tenant(), ofA, a.small(), b.loose(), "1");
      assertEquals(1, TestSql.execute(c, LINE, a.tenant(), ofA, a.small(), a.loose(), "1"));
    }
  }
}
