package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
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
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.api.RecipeShop.Part;

/** What a variant is made of (plan PI13, A16 to A20). */
@QuarkusTest
class RecipeApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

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
                "tracked",
                "lotsTracked",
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

  /** The recipes of a business as stored, with their lines and the audit log. */
  private List<Object> stored(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      List<Object> stored = new ArrayList<>();
      for (String table : List.of("recipe", "recipe_line", "audit_entry"))
        stored.addAll(
            TestSql.rows(c, "SELECT * FROM " + table + " WHERE tenant_id = ? ORDER BY id", tenant));
      return stored;
    }
  }

  // A17
  @Test
  @TestSecurity(
      user = "recipe-saved",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-saved")})
  void aSaveIsTheWholeRecipeAndReplacesTheOneBefore() throws SQLException {
    var r = shop("recipe-saved");
    var s = r.shop();
    save(
            s.tocino(),
            s.small(),
            made(
                "48",
                part(r.casing().variant(), "50"),
                part(r.sugar().variant(), "1.500"),
                part(r.pork().variant(), "10")))
        .then()
        .statusCode(200)
        .body("variantId", is(i(s.small())))
        .body("yield", is(48))
        .body("lines.productName", contains("Pork", "Sugar", "Casing"))
        .body("lines.quantity", contains(10, 1.5f, 50));
    save(
            s.tocino(),
            s.small(),
            made("24", part(r.vinegar().variant(), "0.001"), part(r.pork().variant(), "5.25")))
        .then()
        .statusCode(200);
    recipe(s.tocino(), s.small())
        .then()
        .statusCode(200)
        .body("yield", is(24))
        .body("lines.productName", contains("Pork", "Vinegar"))
        .body("lines.quantity", contains(5.25f, 0.001f));
    recipe(s.tocino(), s.large()).then().statusCode(200).body("yield", nullValue());
    // What is made by the Kilo has a yield of its own with decimals.
    save(s.longganisa(), s.loose(), made("12.5", part(r.pork().variant(), "9999999.999")))
        .then()
        .statusCode(200)
        .body("yield", is(12.5f));
  }

  private static String line(String ingredient, String quantity) {
    return "{\"yield\":48,\"lines\":[{\"ingredientVariantId\":"
        + ingredient
        + ",\"quantity\":"
        + quantity
        + "}]}";
  }

  // A18
  @Test
  @TestSecurity(
      user = "recipe-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-refused")})
  void aRecipeThatCannotBeIsRefusedOnItsFieldAndNothingIsWritten() throws SQLException {
    var r = shop("recipe-refused");
    var s = r.shop();
    try (Connection c = source.getConnection()) {
      r.tocino(c);
      TestSql.execute(c, "UPDATE product_variant SET active = false WHERE id = ?", s.large());
      TestSql.execute(c, "UPDATE product SET active = false WHERE id = ?", r.sugar().product());
    }
    long pork = r.pork().variant();
    long casing = r.casing().variant();
    var good = part(pork, "10");
    var refused = new LinkedHashMap<String, String>();
    refused.put("{\"lines\":[{\"ingredientVariantId\":" + pork + ",\"quantity\":10}]}", "yield");
    for (String yield : List.of("null", "0", "-1", "0.0001", "10000000", "1e400", "1.5"))
      refused.put(made(yield, good), "yield");
    refused.put("{\"yield\":48}", "lines");
    refused.put(made("48"), "lines");
    refused.put(made("48", good, part(pork, "3.25")), "lines");
    var many = new Part[31];
    for (int n = 0; n < many.length; n++) many[n] = part(1_000_000_000L + n, "1");
    refused.put(made("48", many), "lines");
    String ingredient = "lines[0].ingredientVariantId";
    for (String id : List.of("null", "0", "-7")) refused.put(line(id, "10"), ingredient);
    refused.put(line(String.valueOf(s.large()), "1"), ingredient);
    refused.put(line(String.valueOf(r.sugar().variant()), "1.25"), ingredient);
    for (String quantity : List.of("null", "0", "-3", "0.0004", "10000000", "1e400"))
      refused.put(line(String.valueOf(pork), quantity), "lines[0].quantity");
    refused.put(line(String.valueOf(casing), "12.75"), "lines[0].quantity");
    refused.put(made("48", good, part(casing, "12.75")), "lines[1].quantity");
    var before = stored(s.tenant());
    for (var each : refused.entrySet()) {
      String body =
          save(s.tocino(), s.small(), each.getKey())
              .then()
              .statusCode(422)
              .body("errors.keySet()", contains(each.getValue()))
              .extract()
              .asString();
      for (String input : List.of("12.75", "3.25", "1.25", "10000000", "1e400", "Sugar", "500 g"))
        assertEquals(-1, body.indexOf(input), body);
    }
    assertEquals(before, stored(s.tenant()));
    save(s.tocino(), s.small(), made("48", good, part(casing, "12"))).then().statusCode(200);
  }

  // A18
  @Test
  @TestSecurity(
      user = "recipe-largest",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-largest")})
  void aRecipeHasThirtyIngredients() throws SQLException {
    var s = shop("recipe-largest").shop();
    var parts = new Part[30];
    try (Connection c = source.getConnection()) {
      for (int n = 0; n < parts.length; n++)
        parts[n] =
            part(RecipeShop.notForSale(c, s.tenant(), "Spice " + n, "kg").variant(), "0.25");
    }
    save(s.tocino(), s.small(), made("48", parts))
        .then()
        .statusCode(200)
        .body("lines.size()", is(30));
  }

  // A18
  @Test
  @TestSecurity(
      user = "recipe-of-nothing",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-of-nothing")})
  void aRecipeOfOrFromNothingKnownIsNotFoundAndNothingIsWritten() throws SQLException {
    var r = shop("recipe-of-nothing");
    var s = r.shop();
    var good = part(r.pork().variant(), "10");
    var before = stored(s.tenant());
    for (var unknown :
        List.of(
            save(Long.MAX_VALUE, s.small(), made("48", good)),
            save(s.tocino(), Long.MAX_VALUE, made("48", good)),
            save(s.puto(), s.small(), made("48", good)),
            save(s.tocino(), s.small(), made("48", good, part(Long.MAX_VALUE, "1")))))
      unknown.then().statusCode(404).body("detail", is("Not found"));
    assertEquals(before, stored(s.tenant()));
  }

  // A19
  @Test
  @TestSecurity(
      user = "recipe-of-itself",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-of-itself")})
  void nothingIsMadeOfItselfButTwoMayBeMadeOfEachOther() throws SQLException {
    var r = shop("recipe-of-itself");
    var s = r.shop();
    var before = stored(s.tenant());
    save(
            s.tocino(),
            s.small(),
            made("48", part(r.pork().variant(), "10"), part(s.small(), "1")))
        .then()
        .statusCode(422)
        .body("errors.keySet()", contains("lines[1].ingredientVariantId"));
    assertEquals(before, stored(s.tenant()));
    save(s.tocino(), s.small(), made("48", part(s.plain(), "2"))).then().statusCode(200);
    save(s.puto(), s.plain(), made("10", part(s.small(), "1"))).then().statusCode(200);
    // Nor is another variant of the same product itself.
    save(s.tocino(), s.large(), made("10", part(s.small(), "2"))).then().statusCode(200);
  }

  // A17, for what is not sold now
  @Test
  @TestSecurity(
      user = "recipe-not-sold",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-not-sold")})
  void aRecipeIsSavedForARetiredVariantAndForAnInactiveProduct() throws SQLException {
    var r = shop("recipe-not-sold");
    var s = r.shop();
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE product_variant SET active = false WHERE id = ?", s.small());
      TestSql.execute(c, "UPDATE product SET active = false WHERE id = ?", s.puto());
    }
    save(s.tocino(), s.small(), made("48", part(r.pork().variant(), "10")))
        .then()
        .statusCode(200)
        .body("yield", is(48));
    save(s.puto(), s.plain(), made("30", part(r.sugar().variant(), "2")))
        .then()
        .statusCode(200)
        .body("yield", is(30));
  }

  // B16
  @Test
  @TestSecurity(
      user = "recipe-stock",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-stock")})
  void aRecipeSaysWhatThereIsOfWhatGoesInAndWhatOfThatIsExpired() throws SQLException {
    var r = shop("recipe-stock");
    var s = r.shop();
    try (Connection c = source.getConnection()) {
      RecipeShop.recipe(
          c,
          s.small(),
          "48",
          part(r.pork().variant(), "10"),
          part(r.sugar().variant(), "1.5"),
          part(r.vinegar().variant(), "0.25"));
      StockShop.track(c, r.pork().variant(), "12");
      StockShop.lots(c, r.pork().product());
      StockShop.lot(c, r.pork().variant(), "Old", "2027-02-13", "4");
      StockShop.lot(c, r.pork().variant(), "New", "2027-02-14", "3");
      StockShop.track(c, r.sugar().variant(), "-2");
    }
    clock.pin(manila("2027-02-14T07:00:00"));
    var read = recipe(s.tocino(), s.small());
    read.then()
        .statusCode(200)
        .body("tracked", is(true))
        .body("lotsTracked", is(false))
        .body(
            "lines[0].keySet()",
            containsInAnyOrder(
                "ingredientVariantId",
                "productId",
                "productName",
                "variantLabel",
                "unitName",
                "fractional",
                "quantity",
                "active",
                "tracked",
                "onHand",
                "expired"))
        .body("lines.productName", contains("Pork", "Sugar", "Vinegar"))
        .body("lines.tracked", contains(true, true, false))
        .body("lines.onHand", contains(is(19), is(-2), nullValue()))
        .body("lines.expired", contains(is(4), is(0), nullValue()));
    // A save answers with the same, and what is made may have lots of its own, or no stock.
    try (Connection c = source.getConnection()) {
      StockShop.lots(c, s.tocino());
    }
    save(s.tocino(), s.small(), made("48", part(r.pork().variant(), "10")))
        .then()
        .statusCode(200)
        .body("lotsTracked", is(true))
        .body("lines.onHand", contains(19))
        .body("lines.expired", contains(4));
    recipe(s.puto(), s.plain())
        .then()
        .statusCode(200)
        .body("tracked", is(false))
        .body("lotsTracked", is(false));
  }

  // A20
  @Test
  @TestSecurity(
      user = "recipe-removed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-removed")})
  void aRecipeIsRemovedWithItsLinesAndRemovingNoneIsTheSame() throws SQLException {
    var r = shop("recipe-removed");
    var s = r.shop();
    try (Connection c = source.getConnection()) {
      r.tocino(c);
      RecipeShop.recipe(c, s.large(), "10", part(s.small(), "2"));
    }
    var before = stored(s.tenant());
    for (var unknown :
        List.of(
            remove(Long.MAX_VALUE, s.small()),
            remove(s.tocino(), Long.MAX_VALUE),
            remove(s.puto(), s.small())))
      unknown.then().statusCode(404).body("detail", is("Not found"));
    assertEquals(before, stored(s.tenant()));
    for (int time = 0; time < 2; time++) {
      remove(s.tocino(), s.small()).then().statusCode(204);
      recipe(s.tocino(), s.small())
          .then()
          .statusCode(200)
          .body("yield", nullValue())
          .body("lines.size()", is(0));
    }
    recipe(s.tocino(), s.large()).then().statusCode(200).body("yield", is(10));
    save(s.tocino(), s.small(), made("48", part(r.pork().variant(), "10")))
        .then()
        .statusCode(200)
        .body("lines.size()", is(1));
  }

  // Plan PI15, A-P1: goods at one branch are not on the other's shelf.
  @Test
  @TestSecurity(
      user = "recipe-branches",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-branches")})
  void aRecipeSaysNothingOfStockWhileTwoBranchesAreOpen() throws SQLException {
    var r = shop("recipe-branches");
    var s = r.shop();
    long cebu;
    try (Connection c = source.getConnection()) {
      RecipeShop.recipe(
          c, s.small(), "48", part(r.pork().variant(), "10"), part(r.vinegar().variant(), "0.25"));
      StockShop.track(c, r.pork().variant(), "12");
      cebu = BranchFixtures.cebu(c, r.tenant());
    }
    recipe(s.tocino(), s.small())
        .then()
        .statusCode(200)
        .body("lines.tracked", contains(true, false))
        .body("lines.onHand", contains(nullValue(), nullValue()))
        .body("lines.expired", contains(nullValue(), nullValue()));
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE branch SET active = false WHERE id = ?", cebu);
    }
    recipe(s.tocino(), s.small())
        .then()
        .statusCode(200)
        .body("lines.tracked", contains(true, false))
        .body("lines.onHand", contains(is(12), nullValue()))
        .body("lines.expired", contains(is(0), nullValue()));
  }

  // Plan PI15, B-PR2
  @Test
  @TestSecurity(
      user = "recipe-of-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "recipe-of-branch")})
  void aRecipeSaysWhatThereIsAtTheBranchThatIsAsked() throws SQLException {
    var r = shop("recipe-of-branch");
    var s = r.shop();
    long main;
    long cebu;
    try (Connection c = source.getConnection()) {
      long pork = r.pork().variant();
      RecipeShop.recipe(
          c, s.small(), "48", part(pork, "10"), part(r.vinegar().variant(), "0.25"));
      main = BranchFixtures.first(c, r.tenant());
      cebu = BranchFixtures.cebu(c, r.tenant());
      BranchFixtures.stock(c, main, pork, "12");
      BranchFixtures.stock(c, cebu, pork, "3");
      StockShop.lots(c, r.pork().product());
      StockShop.lotAt(c, BranchFixtures.level(c, cebu, pork), "B7", "2020-01-01", "4");
    }
    recipe(s.tocino(), s.small(), "?branchId=" + main)
        .then()
        .statusCode(200)
        .body("lines.tracked", contains(true, false))
        .body("lines.onHand", contains(is(12), nullValue()))
        .body("lines.expired", contains(is(0), nullValue()));
    recipe(s.tocino(), s.small(), "?branchId=" + cebu)
        .then()
        .statusCode(200)
        .body("lines.onHand", contains(is(7), nullValue()))
        .body("lines.expired", contains(is(4), nullValue()));
  }
}
