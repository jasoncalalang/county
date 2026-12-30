package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.anyOf;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.ProductionApi.and;
import static ph.com.ridgewell.county.api.ProductionApi.lines;
import static ph.com.ridgewell.county.api.ProductionApi.made;
import static ph.com.ridgewell.county.api.ProductionApi.madeFor;
import static ph.com.ridgewell.county.api.ProductionApi.moved;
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
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.api.RecipeShop.Part;

/** What was made and what went into it (plan PI13, B6 to B14). */
@QuarkusTest
class ProductionApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  /** The shop with its Tocino recipe, 8 Pack of it, and of what goes in more than 96 take. */
  private static RecipeShop stocked(Connection c, String subject) throws SQLException {
    var r = RecipeShop.make(c, subject);
    r.tocino(c);
    StockShop.track(c, r.shop().small(), "8");
    StockShop.track(c, r.pork().variant(), "25");
    StockShop.track(c, r.sugar().variant(), "4.5");
    StockShop.track(c, r.casing().variant(), "120");
    return r;
  }

  private RecipeShop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return stocked(c, subject);
    }
  }

  private static int i(long id) {
    return Math.toIntExact(id);
  }

  /** The id of a run made now. */
  private static long recorded(Response response) {
    return response.then().statusCode(201).extract().jsonPath().getLong("id");
  }

  /** Who made a movement, by the run it names. */
  private static List<Object> whoMoved(Connection c, long run) throws SQLException {
    return TestSql.rows(
            c,
            "SELECT DISTINCT actor_user_id AS u FROM stock_movement WHERE production_run_id = ?",
            run)
        .stream()
        .map(row -> row.get("u"))
        .toList();
  }

  // B6
  @Test
  @TestSecurity(
      user = "production-run",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-run")})
  void aRunAddsWhatWasMadeAndTakesWhatWentIn() throws SQLException {
    var r = shop("production-run");
    var s = r.shop();
    clock.pin(manila("2027-02-14T07:00:00"));
    var answer =
        ProductionApi.record(
            made(
                s.small(),
                "96",
                part(r.casing().variant(), "100"),
                part(r.pork().variant(), "20"),
                part(r.sugar().variant(), "3")));
    answer
        .then()
        .statusCode(201)
        .body("at", is("2027-02-13T23:00:00Z"))
        .body("variantId", is(i(s.small())))
        .body("productName", is("Tocino"))
        .body("variantLabel", is("250 g"))
        .body("unitName", is("Pack"))
        .body("produced", is(96))
        .body("yield", is(48))
        .body("actorRole", is("owner"))
        .body(
            "lines[0].keySet()",
            containsInAnyOrder(
                "ingredientVariantId",
                "productName",
                "variantLabel",
                "unitName",
                "planned",
                "used"))
        .body(
            "lines.ingredientVariantId",
            contains(i(r.pork().variant()), i(r.sugar().variant()), i(r.casing().variant())))
        .body("lines.productName", contains("Pork", "Sugar", "Casing"))
        .body("lines.variantLabel", contains("", "", ""))
        .body("lines.unitName", contains("Kilo", "Kilo", "pc"))
        .body("lines.planned", contains(20, 3, 100))
        .body("lines.used", contains(20, 3, 100));
    long run = recorded(answer);
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of(
              "produced Tocino none 96",
              "used Pork none -20",
              "used Sugar none -3",
              "used Casing none -100"),
          moved(c, run));
      assertEquals(List.of(AuditRows.owner(c, r.tenant())), whoMoved(c, run));
      assertEquals(List.of("produced 96 104"), StockShop.movements(c, s.small()));
      assertEquals(List.of("used -20 5"), StockShop.movements(c, r.pork().variant()));
      assertEquals(List.of("used -3 1.5"), StockShop.movements(c, r.sugar().variant()));
      assertEquals(List.of("used -100 20"), StockShop.movements(c, r.casing().variant()));
    }
  }

  // B6
  @Test
  @TestSecurity(
      user = "production-staff",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-staff")})
  void whoOfTheStaffMadeItIsOnTheRunAndOnWhatItMoved() throws SQLException {
    RecipeShop r;
    long staff;
    try (Connection c = source.getConnection()) {
      r = stocked(c, "production-staff-owner");
      staff = TestOwners.addStaff(c, r.tenant(), "production-staff");
      TestSql.execute(c, "UPDATE app_user SET display_name = 'Ana' WHERE id = ?", staff);
    }
    var answer =
        ProductionApi.record(made(r.shop().small(), "48", part(r.pork().variant(), "10")));
    answer.then().statusCode(201).body("actorName", is("Ana")).body("actorRole", is("staff"));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(staff), whoMoved(c, recorded(answer)));
    }
  }

  // B7
  @Test
  @TestSecurity(
      user = "production-actual",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-actual")})
  void whatWasUsedIsKeptBesideWhatWasPlannedAndASubstituteWasPlannedAtNothing()
      throws SQLException {
    var r = shop("production-actual");
    long run =
        recorded(
            ProductionApi.record(
                made(
                    r.shop().small(),
                    "96",
                    part(r.pork().variant(), "22"),
                    part(r.sugar().variant(), "0"),
                    part(r.casing().variant(), "100"),
                    part(r.vinegar().variant(), "0.25"))));
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("Pork 20 22", "Sugar 3 0", "Casing 100 100", "Vinegar 0 0.25"), lines(c, run));
      assertEquals(
          List.of("produced Tocino none 96", "used Pork none -22", "used Casing none -100"),
          moved(c, run));
    }
  }

  // B7
  @Test
  @TestSecurity(
      user = "production-no-recipe",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-no-recipe")})
  void aVariantWithNoRecipeAndNothingSentOnlyAdds() throws SQLException {
    var r = shop("production-no-recipe");
    try (Connection c = source.getConnection()) {
      StockShop.track(c, r.shop().large(), "1");
    }
    var answer = ProductionApi.record(made(r.shop().large(), "12"));
    answer.then().statusCode(201).body("yield", nullValue()).body("lines", empty());
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("produced Tocino none 12"), moved(c, recorded(answer)));
      assertEquals(List.of("produced 12 13"), StockShop.movements(c, r.shop().large()));
    }
  }

  // B8
  @Test
  @TestSecurity(
      user = "production-untracked",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-untracked")})
  void whatIsNotTrackedIsOnTheRunAndDoesNotMove() throws SQLException {
    var r = shop("production-untracked");
    long puto = r.shop().plain();
    try (Connection c = source.getConnection()) {
      RecipeShop.recipe(
          c, puto, "10", part(r.vinegar().variant(), "0.5"), part(r.sugar().variant(), "1"));
    }
    var answer =
        ProductionApi.record(
            made(puto, "20", part(r.vinegar().variant(), "1"), part(r.sugar().variant(), "2")));
    answer
        .then()
        .statusCode(201)
        .body("productName", is("Puto"))
        .body("produced", is(20))
        .body("lines.productName", contains("Sugar", "Vinegar"))
        .body("lines.planned", contains(2, 1))
        .body("lines.used", contains(2, 1));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("used Sugar none -2"), moved(c, recorded(answer)));
    }
  }

  // B35
  @Test
  @TestSecurity(
      user = "production-every-ingredient",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-every-ingredient")})
  void anIngredientOfTheRecipeThatWasNotSentIsOnTheRunAsNotUsed() throws SQLException {
    var r = shop("production-every-ingredient");
    var sent = new Part[] {
      part(r.sugar().variant(), "3"), part(r.casing().variant(), "100")
    };
    var answer = ProductionApi.record(made(r.shop().small(), "96", sent));
    answer
        .then()
        .statusCode(201)
        .body("lines.productName", contains("Pork", "Sugar", "Casing"))
        .body("lines.unitName", contains("Kilo", "Kilo", "pc"))
        .body("lines.planned", contains(20, 3, 100))
        .body("lines.used", contains(0, 3, 100));
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("produced Tocino none 96", "used Sugar none -3", "used Casing none -100"),
          moved(c, recorded(answer)));
      // Added by the owner after the dialog was opened.
      TestSql.execute(
          c,
          "INSERT INTO recipe_line(tenant_id,recipe_id,made_variant_id,ingredient_variant_id,"
              + "quantity) SELECT tenant_id, id, variant_id, ?, 2 FROM recipe WHERE variant_id = ?",
          r.vinegar().variant(),
          r.shop().small());
    }
    var later = ProductionApi.record(made(r.shop().small(), "96", sent));
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("Pork 20 0", "Sugar 3 3", "Casing 100 100", "Vinegar 4 0"),
          lines(c, recorded(later)));
    }
  }

  // B9
  @Test
  @TestSecurity(
      user = "production-short",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-short")})
  void moreOfAnIngredientThanIsOnHandIsUsedAndLeavesLessThanNothing() throws SQLException {
    var r = shop("production-short");
    try (Connection c = source.getConnection()) {
      StockShop.track(c, r.pork().variant(), "3");
    }
    ProductionApi.record(made(r.shop().small(), "24", part(r.pork().variant(), "5")))
        .then()
        .statusCode(201);
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("used -5 -2"), StockShop.movements(c, r.pork().variant()));
    }
  }

  // B11
  @Test
  @TestSecurity(
      user = "production-most",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-most")})
  void moreThanMayBeOnHandIsRefusedOnWhatWasMade() throws SQLException {
    var r = shop("production-most");
    try (Connection c = source.getConnection()) {
      StockShop.track(c, r.shop().small(), "9999990");
    }
    ProductionApi.record(made(r.shop().small(), "10", part(r.pork().variant(), "2")))
        .then()
        .statusCode(422)
        .body("errors", is(Map.of("produced", "On hand would be above 9999999.999")));
    try (Connection c = source.getConnection()) {
      assertEquals(0, ProductionApi.runs(c, r.tenant()));
      assertEquals(List.of(), StockShop.movements(c, r.pork().variant()));
    }
    ProductionApi.record(made(r.shop().small(), "9", part(r.pork().variant(), "2")))
        .then()
        .statusCode(201);
    // Of what is not tracked nothing is on hand, so there is nothing to pass.
    ProductionApi.record(made(r.shop().plain(), "9999999")).then().statusCode(201);
  }

  private List<Object> stored(StockShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return ProductionApi.stored(c, s);
    }
  }

  /** The body with one field left out, or with another value for it. */
  private static String with(String body, String field, String value) {
    String pattern = "\"" + field + "\":(\"[^\"]*\"|\\[.*?]|[^,}]+),?";
    String other = value == null ? "" : "\"" + field + "\":" + value + ",";
    return body.replaceFirst(pattern, other).replace(",}", "}");
  }

  // B10
  @Test
  @TestSecurity(
      user = "production-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-refused")})
  void aRunThatCannotBeIsRefusedOnItsFieldAndNothingIsWritten() throws SQLException {
    var r = shop("production-refused");
    var s = r.shop();
    long pork = r.pork().variant();
    long casing = r.casing().variant();
    var good = part(pork, "10");
    var refused = new LinkedHashMap<String, String>();
    String rightful = made(s.small(), "48", good);
    for (String id : new String[] {null, "null", "0", "-7"})
      refused.put(with(rightful, "variantId", id), "variantId");
    for (String produced :
        new String[] {null, "null", "0", "-3", "0.0004", "10000000", "1e400", "12.75"})
      refused.put(with(rightful, "produced", produced), "produced");
    refused.put(made(s.loose(), "3.2525", good), "produced");
    for (String lines : new String[] {null, "null"})
      refused.put(with(rightful, "lines", lines), "lines");
    refused.put(made(s.small(), "48", good, part(pork, "3.25")), "lines");
    var many = new Part[31];
    for (int n = 0; n < many.length; n++) many[n] = part(1_000_000_000L + n, "1");
    refused.put(made(s.small(), "48", many), "lines");
    String ingredient = "lines[0].ingredientVariantId";
    for (String id : new String[] {null, "null", "0", "-7"})
      refused.put(with(rightful, "ingredientVariantId", id), ingredient);
    refused.put(made(s.small(), "48", good, part(s.small(), "1")), "lines[1].ingredientVariantId");
    for (String used : new String[] {null, "null", "-3", "3.2525", "10000000", "1e400"})
      refused.put(with(rightful, "used", used), "lines[0].used");
    refused.put(made(s.small(), "48", good, part(casing, "12.75")), "lines[1].used");
    for (String key : new String[] {null, "null", "\"12.75\""})
      refused.put(with(rightful, "idempotencyKey", key), "idempotencyKey");
    for (String day :
        // PostgreSQL has no year 0: it would be kept as another day than the one sent.
        new String[] {"\"\"", "\"0000-01-01\"", "\"2027-02-30\"", "\"14/02/2027\"", "\"+12027-02-14\"", "20270214"})
      refused.put(and(rightful, "forDate", day), "forDate");
    var before = stored(s);
    for (var each : refused.entrySet()) {
      String body =
          ProductionApi.record(each.getKey())
              .then()
              .statusCode(422)
              .body("errors.keySet()", contains(each.getValue()))
              .extract()
              .asString();
      for (String input : List.of("12.75", "3.25", "10000000", "1e400", "2027", "Pork", "Tocino"))
        assertEquals(-1, body.indexOf(input), body);
    }
    assertEquals(before, stored(s));
    ProductionApi.record(rightful).then().statusCode(201);
  }

  // B10
  @Test
  @TestSecurity(
      user = "production-largest",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-largest")})
  void aRunOfTheMostWithThirtyIngredientsIsKept() throws SQLException {
    var s = shop("production-largest").shop();
    var used = new Part[30];
    try (Connection c = source.getConnection()) {
      for (int n = 0; n < used.length; n++)
        used[n] =
            part(
                RecipeShop.notForSale(c, s.tenant(), "Spice " + n, "kg").variant(),
                n == 0 ? "0e-100000" : "9999999.999");
      RecipeShop.recipe(c, s.loose(), "0.001", part(used[1].ingredient(), "9999999.999"));
    }
    ProductionApi.record(made(s.loose(), "9999999.999", used))
        .then()
        .statusCode(201)
        .body("produced", is(9999999.999f))
        .body("lines.size()", is(30))
        .body("lines.used[0]", is(0))
        .body("lines.used[1]", is(9999999.999f))
        .body("lines.planned[1]", is(9.999999998e16f));
  }

  // B10
  @Test
  @TestSecurity(
      user = "production-of-nothing",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-of-nothing")})
  void aRunOfOrFromNothingKnownIsNotFoundAndNothingIsWritten() throws SQLException {
    var r = shop("production-of-nothing");
    RecipeShop other;
    try (Connection c = source.getConnection()) {
      other = stocked(c, "production-of-nothing-other");
    }
    var good = part(r.pork().variant(), "10");
    var before = List.of(stored(r.shop()), stored(other.shop()));
    for (String unknown :
        List.of(
            made(Long.MAX_VALUE, "48", good),
            made(other.shop().small(), "48", good),
            made(r.shop().small(), "48", good, part(Long.MAX_VALUE, "1")),
            made(r.shop().small(), "48", good, part(other.pork().variant(), "1"))))
      ProductionApi.record(unknown).then().statusCode(404).body("detail", is("Not found"));
    assertEquals(before, List.of(stored(r.shop()), stored(other.shop())));
    ProductionApi.record(made(r.shop().small(), "48", good)).then().statusCode(201);
  }

  // B12
  @Test
  @TestSecurity(
      user = "production-again",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-again")})
  void theSameRunSentAgainIsTheRunItMadeWhateverBecameOfTheStockSince() throws SQLException {
    var r = shop("production-again");
    var s = r.shop();
    long pork = r.pork().variant();
    long sugar = r.sugar().variant();
    UUID key = UUID.randomUUID();
    clock.pin(manila("2027-02-14T07:00:00"));
    String first =
        ProductionApi.record(made(s.small(), "96", key, part(pork, "20"), part(sugar, "3")))
            .then()
            .statusCode(201)
            .extract()
            .asString();
    clock.pin(manila("2027-02-15T07:00:00"));
    StockApi.stop(r.sugar().product()).then().statusCode(200);
    StockApi.count(pork, "0", "5").then().statusCode(201);
    try (Connection c = source.getConnection()) {
      StockShop.track(c, s.small(), "9999999");
      TestSql.execute(c, "UPDATE product SET name = 'Tocino 2' WHERE id = ?", s.tocino());
    }
    var before = stored(s);
    for (String again :
        List.of(
            made(s.small(), "96", key, part(pork, "20"), part(sugar, "3")),
            made(s.small(), "96.000", key, part(sugar, "3.0"), part(pork, "2e1"))))
      assertEquals(first, ProductionApi.record(again).then().statusCode(200).extract().asString());
    assertEquals(before, stored(s));
  }

  // B12
  @Test
  @TestSecurity(
      user = "production-spent",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-spent")})
  void aKeyThatMadeAnotherRunIsRefusedBeforeEverythingElse() throws SQLException {
    var r = shop("production-spent");
    var s = r.shop();
    var pork = part(r.pork().variant(), "20");
    var sugar = part(r.sugar().variant(), "3");
    UUID key = UUID.randomUUID();
    ProductionApi.record(made(s.small(), "96", key, pork, sugar)).then().statusCode(201);
    var before = stored(s);
    for (String other :
        List.of(
            made(s.small(), "95", key, pork, sugar),
            made(s.small(), "0", key, pork, sugar),
            made(s.small(), "96", key, part(r.pork().variant(), "19"), sugar),
            made(s.small(), "96", key, pork),
            made(s.small(), "96", key, pork, sugar, part(r.casing().variant(), "100")),
            made(s.small(), "96", key, pork, sugar, sugar),
            made(s.small(), "96", key, pork, part(r.casing().variant(), "3")),
            made(s.large(), "96", key, pork, sugar)))
      ProductionApi.record(other)
          .then()
          .statusCode(409)
          .body("detail", is("Idempotency key already used"))
          .body("errors", anyOf(nullValue(), is(Map.of())));
    assertEquals(before, stored(s));
  }

  // B35
  @Test
  @TestSecurity(
      user = "production-again-unused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-again-unused")})
  void aRunSentAgainIsTheSameWithOrWithoutWhatWasNotUsed() throws SQLException {
    var r = shop("production-again-unused");
    var sugar = part(r.sugar().variant(), "3");
    UUID key = UUID.randomUUID();
    long run = recorded(ProductionApi.record(made(r.shop().small(), "96", key, sugar)));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("Pork 20 0", "Sugar 3 3", "Casing 100 0"), lines(c, run));
    }
    for (var sent :
        List.of(
            new Part[] {sugar},
            new Part[] {sugar, part(r.pork().variant(), "0")},
            new Part[] {part(r.vinegar().variant(), "0.0"), sugar}))
      ProductionApi.record(made(r.shop().small(), "96", key, sent))
          .then()
          .statusCode(200)
          .body("id", is(i(run)));
    ProductionApi.record(made(r.shop().small(), "96", key)).then().statusCode(409);
  }

  // B36
  @Test
  @TestSecurity(
      user = "production-for-a-day",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-for-a-day")})
  void aRunKeepsTheDayItWasForAndSentAgainForAnotherDayIsAnotherRun() throws SQLException {
    var r = shop("production-for-a-day");
    var s = r.shop();
    var day = LocalDate.of(2027, 2, 14);
    UUID key = UUID.randomUUID();
    String rightful = made(s.small(), "96", key, part(r.pork().variant(), "20"));
    String first =
        ProductionApi.record(madeFor(day, rightful))
            .then()
            .statusCode(201)
            .body("forDate", is("2027-02-14"))
            .extract()
            .asString();
    var before = stored(s);
    assertEquals(
        first,
        ProductionApi.record(madeFor(day, rightful)).then().statusCode(200).extract().asString());
    for (String other :
        List.of(madeFor(day.plusDays(1), rightful), and(rightful, "forDate", "null"), rightful))
      ProductionApi.record(other)
          .then()
          .statusCode(409)
          .body("detail", is("Idempotency key already used"));
    assertEquals(before, stored(s));

    // It moves no stock, so it has no range: the year is only compared with a day's.
    for (String any : List.of("0001-01-01", "9999-12-31")) {
      String run = and(made(s.small(), "1"), "forDate", "\"" + any + "\"");
      ProductionApi.record(run).then().statusCode(201).body("forDate", is(any));
      ProductionApi.record(run).then().statusCode(200).body("forDate", is(any));
    }
    UUID none = UUID.randomUUID();
    ProductionApi.record(made(s.small(), "1", none))
        .then()
        .statusCode(201)
        .body("forDate", nullValue());
    ProductionApi.record(and(made(s.small(), "1", none), "forDate", "null"))
        .then()
        .statusCode(200);
    ProductionApi.record(madeFor(day, made(s.small(), "1", none))).then().statusCode(409);
  }

  // B13
  @Test
  @TestSecurity(
      user = "production-told",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-told")})
  void whatARequestSaysOfWhatTheServerKnowsIsNotRead() throws SQLException {
    var r = shop("production-told");
    RecipeShop other;
    try (Connection c = source.getConnection()) {
      other = stocked(c, "production-told-other");
      clock.pin(manila("2027-02-14T07:00:00"));
      String body =
          "{\"yield\":7,\"at\":\"2020-01-01T00:00:00Z\",\"actorUserId\":"
              + AuditRows.owner(c, other.tenant())
              + ",\"actorName\":\"Someone\",\"actorRole\":\"staff\",\"tenantId\":"
              + other.tenant()
              + ",\"onHand\":1000,\"id\":7,\"productName\":\"Something\","
              + made(r.shop().small(), "96", part(r.pork().variant(), "20"))
                  .substring(1)
                  .replace(
                      "\"used\":20",
                      "\"used\":20,\"planned\":999,\"onHand\":1000,\"productName\":\"Tofu\"");
      var answer = ProductionApi.record(body);
      answer
          .then()
          .statusCode(201)
          .body("yield", is(48))
          .body("at", is("2027-02-13T23:00:00Z"))
          .body("productName", is("Tocino"))
          .body("actorRole", is("owner"))
          .body("lines.productName", contains("Pork", "Sugar", "Casing"))
          .body("lines.planned", contains(20, 3, 100));
      long run = recorded(answer);
      assertEquals(List.of(AuditRows.owner(c, r.tenant())), whoMoved(c, run));
      assertEquals(1, ProductionApi.runs(c, r.tenant()));
      assertEquals(0, ProductionApi.runs(c, other.tenant()));
      assertEquals(List.of("used -20 5"), StockShop.movements(c, r.pork().variant()));
    }
  }

  // B14
  @Test
  @TestSecurity(
      user = "production-history",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "production-history")})
  void aRecipeChangedOrRemovedLaterChangesNoRun() throws SQLException {
    var r = shop("production-history");
    var s = r.shop();
    String body = made(s.small(), "96", part(r.pork().variant(), "22"));
    String first = ProductionApi.record(body).then().statusCode(201).extract().asString();
    long tocino = s.tocino();
    RecipeApi.save(tocino, s.small(), RecipeApi.made("24", part(r.sugar().variant(), "9")))
        .then()
        .statusCode(200);
    assertEquals(first, ProductionApi.record(body).then().statusCode(200).extract().asString());
    RecipeApi.remove(tocino, s.small()).then().statusCode(204);
    assertEquals(first, ProductionApi.record(body).then().statusCode(200).extract().asString());
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("used -22 3"), StockShop.movements(c, r.pork().variant()));
      assertEquals(List.of("produced 96 104"), StockShop.movements(c, s.small()));
    }
  }
}
