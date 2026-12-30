package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.by;
import static ph.com.ridgewell.county.api.ProductUnitApiTest.change;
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
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** Recipes saved while what they name changes (plan PI13, A23 and A24), on real locks. */
@QuarkusTest
class RecipeConcurrencyTest {
  /** The lock a service takes to write the row; a foreign key's check of it does not wait. */
  private static final String HOLD = "SELECT id FROM product WHERE id = ? FOR NO KEY UPDATE";

  /** The same for a row nobody has locked, and no row for one somebody has. */
  private static final String FREE = HOLD + " SKIP LOCKED";

  @Inject AgroalDataSource source;

  private RecipeShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return RecipeShop.make(c, subject);
    }
  }

  private long unit(RecipeShop r, String code) throws SQLException {
    try (Connection c = source.getConnection()) {
      return UnitFixtures.seeded(c, r.tenant(), code);
    }
  }

  /** The recipe of the Tocino's 250 g from Pork and Sugar: Sugar's product is locked last. */
  private static Supplier<Response> fromPorkAndSugar(RecipeShop r) {
    return () ->
        save(
            r.shop().tocino(),
            r.shop().small(),
            made("48", part(r.sugar().variant(), "1.5"), part(r.pork().variant(), "10")));
  }

  // A23
  @Test
  @TestSecurity(
      user = "recipe-lock-unit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-lock-unit")})
  void aUnitChangeOfAnIngredientWaitsForTheSaveThatNamesItAndIsRefused() throws Exception {
    var r = shop("recipe-lock-unit");
    long pack = unit(r, "pack");
    var responses =
        BlockedRequest.whileChained(
            source,
            holder -> TestSql.rows(holder, HOLD, r.sugar().product()),
            fromPorkAndSugar(r),
            () -> ProductUnitApiTest.save(r.pork().product(), change("Pork", by(pack), "0")));
    responses.get(0).then().statusCode(200);
    responses
        .get(1)
        .then()
        .statusCode(409)
        .body("detail", is("Unit cannot change while a recipe makes or uses this product"));
  }

  // A23
  @Test
  @TestSecurity(
      user = "recipe-lock-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-lock-refused")})
  void aUnitChangeThatWaitedForARefusedSaveIsMade() throws Exception {
    var r = shop("recipe-lock-refused");
    long pack = unit(r, "pack");
    var responses =
        BlockedRequest.whileChained(
            source,
            holder -> {
              TestSql.rows(holder, HOLD, r.sugar().product());
              TestSql.execute(
                  holder,
                  "UPDATE product_variant SET active = false WHERE id = ?",
                  r.sugar().variant());
            },
            fromPorkAndSugar(r),
            () -> ProductUnitApiTest.save(r.pork().product(), change("Pork", by(pack), "0")));
    // What is retired while the save waits for it is refused: its row is read after the lock.
    responses
        .get(0)
        .then()
        .statusCode(422)
        .body("errors.keySet()", contains("lines[0].ingredientVariantId"));
    responses.get(1).then().statusCode(200).body("unit", is("Pack"));
  }

  // A24
  @Test
  @TestSecurity(
      user = "recipe-lock-saves",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-lock-saves")})
  void ofTwoSavesAtOnceTheSecondReplacesTheFirst() throws Exception {
    var r = shop("recipe-lock-saves");
    var s = r.shop();
    var responses =
        BlockedRequest.whileHeldByAll(
            source,
            holder -> TestSql.rows(holder, HOLD, s.tocino()),
            true,
            List.of(
                fromPorkAndSugar(r),
                () ->
                    save(
                        s.tocino(), s.small(), made("48", part(r.casing().variant(), "50")))));
    for (var response : responses) response.then().statusCode(200);
    var stored = recipe(s.tocino(), s.small()).then().statusCode(200).extract().jsonPath();
    var names = stored.getList("lines.productName");
    assertEquals(names.size() == 1 ? List.of("Casing") : List.of("Pork", "Sugar"), names);
    try (Connection c = source.getConnection()) {
      assertEquals(
          1,
          TestSql.rows(c, "SELECT id FROM recipe WHERE tenant_id = ?", r.tenant()).size());
      assertEquals(
          List.of("recipe_saved", "recipe_saved"), AuditRows.actions(c, r.tenant()));
    }
  }

  /** Saves while the first product is held, and finds the second not locked yet. */
  private void waitsForTheFirstWithoutTheSecond(
      long first, long second, Supplier<Response> saveOfBoth) throws Exception {
    BlockedRequest.whileHeldByAll(
            source,
            holder -> TestSql.rows(holder, HOLD, first),
            holder ->
                assertEquals(
                    1, TestSql.rows(holder, FREE, second).size(), "locked before the lower id"),
            true,
            List.of(saveOfBoth))
        .getFirst()
        .then()
        .statusCode(200);
  }

  // The order of ADR 0013 and ADR 0015, for A24
  @Test
  @TestSecurity(
      user = "recipe-lock-order",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-lock-order")})
  void aSaveLocksByAscendingIdWhetherWhatItMakesComesFirstOrLast() throws Exception {
    var r = shop("recipe-lock-order");
    var s = r.shop();
    var pork = r.pork();
    waitsForTheFirstWithoutTheSecond(
        s.tocino(),
        pork.product(),
        () -> save(pork.product(), pork.variant(), made("10", part(s.small(), "2"))));
    waitsForTheFirstWithoutTheSecond(
        s.tocino(),
        pork.product(),
        () -> save(s.tocino(), s.small(), made("48", part(pork.variant(), "10"))));
  }

  // Beside A24
  @Test
  @TestSecurity(
      user = "recipe-lock-removal",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-lock-removal")})
  void aRemovalWaitsForASaveOfTheRecipeAndRecordsWhatThatLeft() throws Exception {
    var r = shop("recipe-lock-removal");
    var s = r.shop();
    try (Connection c = source.getConnection()) {
      r.tocino(c);
    }
    BlockedRequest.whileHeld(
            source,
            holder -> {
              TestSql.rows(holder, HOLD, s.tocino());
              TestSql.execute(
                  holder, "UPDATE recipe SET yield = 24 WHERE variant_id = ?", s.small());
            },
            true,
            () -> remove(s.tocino(), s.small()))
        .then()
        .statusCode(204);
    recipe(s.tocino(), s.small()).then().statusCode(200).body("lines.size()", is(0));
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("recipe_yield 24 -> null", "recipe_ingredients null -> null"),
          AuditRows.changes(c, AuditRows.id(AuditRows.only(c, r.tenant()), "id")));
    }
  }
}
