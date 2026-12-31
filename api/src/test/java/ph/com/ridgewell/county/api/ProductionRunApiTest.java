package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static ph.com.ridgewell.county.TestClock.manila;
import static ph.com.ridgewell.county.api.DiscrepancyFixtures.ham;
import static ph.com.ridgewell.county.api.ProductionApi.made;
import static ph.com.ridgewell.county.api.ProductionApi.madeFor;
import static ph.com.ridgewell.county.api.RecipeShop.part;
import static ph.com.ridgewell.county.api.StockShop.line;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/**
 * The production run counts confirmed orders and reports placed ones as still unconfirmed;
 * delivered and cancelled orders belong to neither, and neither do another business's.
 */
@QuarkusTest
class ProductionRunApiTest {
  /** The Manila date of the pinned clock, at an hour when it is still the day before in UTC. */
  private static final LocalDate DAY = LocalDate.of(2027, 2, 14);

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private void order(Connection c, DiscrepancyFixtures.Shop s, String status, String quantity)
      throws SQLException {
    DiscrepancyFixtures.order(c, s, s.rosa(), status, ham(s, quantity));
  }

  @Test
  @TestSecurity(
      user = "run-statuses",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "run-statuses")})
  void onlyConfirmedOrdersAreProducedAndPlacedOnesArePendingForTheOwnersBusinessOnly()
      throws SQLException {
    String date;
    try (Connection c = source.getConnection()) {
      var mine = DiscrepancyFixtures.shop(c, "run-statuses");
      var other = DiscrepancyFixtures.shop(c, "run-statuses-other");
      order(c, mine, "confirmed", "10");
      order(c, mine, "confirmed", "4");
      order(c, mine, "placed", "5");
      order(c, mine, "placed", "6");
      order(c, mine, "delivered", "7");
      order(c, mine, "cancelled", "3");
      order(c, other, "confirmed", "100");
      order(c, other, "placed", "200");
      date = TestSql.one(c, "SELECT current_date::text AS d").get("d").toString();
      given()
          .basePath("")
          .get("/api/production-run?date=" + date)
          .then()
          .statusCode(200)
          .body("date", is(date))
          .body("lines", hasSize(1))
          .body("lines[0].productId", is((int) mine.ham()))
          .body("lines[0].quantity", is(14))
          .body("lines[0].orderCount", is(2))
          .body("unconfirmedCount", is(2));
    }
  }

  @Test
  @TestSecurity(
      user = "run-none-confirmed",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "run-none-confirmed")})
  void aDayWithOnlyPlacedDeliveredAndCancelledOrdersProducesNothing() throws SQLException {
    String date;
    try (Connection c = source.getConnection()) {
      var mine = DiscrepancyFixtures.shop(c, "run-none-confirmed");
      order(c, mine, "placed", "5");
      order(c, mine, "delivered", "7");
      order(c, mine, "cancelled", "3");
      date = TestSql.one(c, "SELECT current_date::text AS d").get("d").toString();
    }
    given()
        .basePath("")
        .get("/api/production-run?date=" + date)
        .then()
        .statusCode(200)
        .body("lines", empty())
        .body("unconfirmedCount", is(1));
  }

  private static void confirmed(
      Connection c, DiscrepancyFixtures.Shop s, String unit, String quantity) throws SQLException {
    DiscrepancyFixtures.order(
        c,
        s,
        s.rosa(),
        "confirmed",
        new DiscrepancyFixtures.Line(s.ham(), "Hamonado", unit, quantity, "120.00"));
  }

  private static io.restassured.response.ValidatableResponse run(Connection c) throws SQLException {
    String date = TestSql.one(c, "SELECT current_date::text AS d").get("d").toString();
    return given()
        .basePath("")
        .get("/api/production-run?date=" + date)
        .then()
        .statusCode(200);
  }

  // Plan PI9, R1
  @Test
  @TestSecurity(
      user = "run-renamed-unit",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "run-renamed-unit")})
  void aUnitRenamedBetweenTwoOrdersIsOneRowUnderItsNameOfToday() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = DiscrepancyFixtures.shop(c, "run-renamed-unit");
      long tray = UnitFixtures.unit(c, s.tenant(), "Tray", false);
      UnitFixtures.put(c, s.ham(), tray);
      confirmed(c, s, "Tray", "2");
      UnitFixtures.rename(c, tray, "Crate");
      confirmed(c, s, "Crate", "3");
      run(c)
          .body("lines.unit", contains("Crate"))
          .body("lines.quantity", contains(5))
          .body("lines.orderCount", contains(2));
    }
  }

  // Plan PI9, R1 and decision 22: rows the migration leaves, whose line and product had parted.
  @Test
  @TestSecurity(
      user = "run-parted-units",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "run-parted-units")})
  void whatWasOrderedInKgIsNeverAddedToPacksAndWholeUnitsAreOneRow() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = DiscrepancyFixtures.shop(c, "run-parted-units");
      confirmed(c, s, "kg", "0.5");
      confirmed(c, s, "pack", "3");
      run(c)
          .body("lines.productId", contains((int) s.ham(), (int) s.ham()))
          .body("lines.unit", containsInAnyOrder("pack", "kg"))
          .body("lines.find { it.unit == 'kg' }.quantity", is(0.5f))
          .body("lines.find { it.unit == 'pack' }.quantity", is(3));
    }
  }

  // Plan PI9, decision 22
  @Test
  @TestSecurity(
      user = "run-two-whole-units",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "run-two-whole-units")})
  void linesInAnotherWholeUnitThanTheProductsOfTodayAreInItsOneRow() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = DiscrepancyFixtures.shop(c, "run-two-whole-units");
      confirmed(c, s, "pc", "2");
      confirmed(c, s, "pack", "3");
      run(c).body("lines.unit", contains("pack")).body("lines.quantity", contains(5));
    }
  }

  /** Places these lines as Ben and confirms the order for today. */
  private static void ordered(Connection c, String ben, String... lines) throws SQLException {
    TestSql.execute(
        c,
        "UPDATE sales_order SET status = 'confirmed', delivery_date = current_date WHERE id = ?",
        SellingUnitOrderingApiTest.placed(ben, lines));
  }

  // Plan PI9, R2
  @Test
  @TestSecurity(
      user = "run-selling-units",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "run-selling-units")})
  void whatWasOrderedByTheCaseIsMadeInPacksWithTheRest() throws SQLException {
    try (Connection c = source.getConnection()) {
      CaseShop s = CaseShop.make(c, "run-selling-units");
      ordered(
          c,
          s.ben(),
          SellingUnitOrderingApiTest.by(s.crate(), "2"),
          SellingUnitOrderingApiTest.by(s.pack(), "5"));
      run(c)
          .body("lines.productId", contains((int) s.ham()))
          .body("lines.unit", contains("pack"))
          .body("lines.quantity", contains(53))
          .body("lines.orderCount", contains(1));
    }
  }

  // Plan PI9, R2: a whole bigger unit of a base that takes fractions.
  @Test
  @TestSecurity(
      user = "run-selling-sacks",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "run-selling-sacks")})
  void whatWasOrderedByTheSackIsMadeInKgWithTheRest() throws SQLException {
    try (Connection c = source.getConnection()) {
      CaseShop s = CaseShop.make(c, "run-selling-sacks");
      long sack =
          SellingUnitFixtures.bigger(
              c, s.rice(), UnitFixtures.unit(c, s.tenant(), "Sack", false), 25, "2300");
      ordered(
          c,
          s.ben(),
          SellingUnitOrderingApiTest.by(sack, "2"),
          SellingUnitOrderingApiTest.by(s.kg(), "0.5"));
      run(c)
          .body("lines.productId", contains((int) s.rice()))
          .body("lines.unit", contains("kg"))
          .body("lines.quantity", contains(50.5f));
    }
  }

  private static void label(Connection c, long variant, String label) throws SQLException {
    TestSql.execute(c, "UPDATE product_variant SET label = ? WHERE id = ?", label, variant);
  }

  // Plan PI10, R1
  @Test
  @TestSecurity(
      user = "run-variants",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "run-variants")})
  void eachVariantIsMadeOnItsOwnLineUnderItsLabelOfToday() throws SQLException {
    try (Connection c = source.getConnection()) {
      SizeShop s = SizeShop.make(c, "run-variants");
      long crate = SellingUnitFixtures.sold(c, s.small(), s.crate(), 24, "2700");
      ordered(
          c,
          s.ben(),
          SellingUnitOrderingApiTest.by(s.kg(), "1.5"),
          SellingUnitOrderingApiTest.by(s.largePack(), "3"),
          SellingUnitOrderingApiTest.by(crate, "1"),
          SellingUnitOrderingApiTest.by(s.smallPack(), "2"));
      label(c, s.small(), "Small");
      run(c)
          .body("lines.productId", contains((int) s.ham(), (int) s.ham(), (int) s.rice()))
          .body("lines.variantId[0..1]", contains((int) s.small(), (int) s.large()))
          .body("lines.variantLabel", contains("Small", "500 g", ""))
          .body("lines.unit", contains("pack", "pack", "kg"))
          .body("lines.quantity", contains(26, 3, 1.5f))
          .body("lines.orderCount", contains(1, 1, 1));
    }
  }

  // Plan PI10, R1, on PI9's decision 22
  @Test
  @TestSecurity(
      user = "run-variant-parted",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "run-variant-parted")})
  void whatOneVariantWasOrderedByInKgIsNeverAddedToItsPacksOrToAnothers() throws SQLException {
    try (Connection c = source.getConnection()) {
      SizeShop s = SizeShop.make(c, "run-variant-parted");
      ordered(c, s.ben(), SellingUnitOrderingApiTest.by(s.largePack(), "4"));
      confirmed(c, s.base(), "kg", "0.5");
      confirmed(c, s.base(), "pack", "3");
      run(c)
          .body(
              "lines.variantId", contains((int) s.small(), (int) s.small(), (int) s.large()))
          .body("lines.unit", contains("pack", "kg", "pack"))
          .body("lines.quantity", contains(3, 0.5f, 4));
    }
  }

  // Plan PI10, R1
  @Test
  @TestSecurity(
      user = "run-variant-twins",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "run-variant-twins")})
  void aRetiredVariantIsNotAddedToTheActiveOneWithItsLabel() throws SQLException {
    try (Connection c = source.getConnection()) {
      SizeShop s = SizeShop.make(c, "run-variant-twins");
      ordered(
          c,
          s.ben(),
          SellingUnitOrderingApiTest.by(s.largePack(), "5"),
          SellingUnitOrderingApiTest.by(s.smallPack(), "2"));
      TestSql.execute(c, "UPDATE product_variant SET active = false WHERE id = ?", s.small());
      label(c, s.large(), "250 g");
      run(c)
          .body("lines.variantId", contains((int) s.small(), (int) s.large()))
          .body("lines.variantLabel", contains("250 g", "250 g"))
          .body("lines.quantity", contains(2, 5));
    }
  }

  /** An order of Rosa's for the pinned day. */
  private static void due(Connection c, RecipeShop r, String status, StockShop.Line... lines)
      throws SQLException {
    TestSql.execute(
        c,
        "UPDATE sales_order SET delivery_date = ?::date WHERE id = ?",
        DAY.toString(),
        r.shop().order(c, status, lines));
  }

  private io.restassured.response.ValidatableResponse day() {
    return day("");
  }

  private io.restassured.response.ValidatableResponse day(String query) {
    clock.pin(manila(DAY + "T07:00:00"));
    return given()
        .basePath("")
        .get("/api/production-run?date=" + DAY + query)
        .then()
        .statusCode(200)
        .body("date", is(DAY.toString()));
  }

  private static int i(long id) {
    return Math.toIntExact(id);
  }

  // Plan PI13, A25
  @Test
  @TestSecurity(
      user = "run-ingredients",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "run-ingredients")})
  void theDayListsWhatItsRecipesTakeAndWhatThereIsOfIt() throws SQLException {
    RecipeShop r;
    try (Connection c = source.getConnection()) {
      r = RecipeShop.make(c, "run-ingredients");
      var s = r.shop();
      r.tocino(c);
      RecipeShop.recipe(
          c,
          s.large(),
          "3",
          part(r.pork().variant(), "1"),
          part(r.casing().variant(), "2"),
          part(r.vinegar().variant(), "0.1"));
      StockShop.track(c, s.small(), "8");
      StockShop.track(c, s.large(), "5");
      StockShop.lots(c, s.tocino());
      StockShop.lot(c, s.small(), "B7", DAY.minusDays(1).toString(), "4");
      StockShop.track(c, r.pork().variant(), "25");
      StockShop.track(c, r.sugar().variant(), "2");
      StockShop.track(c, r.casing().variant(), "-3");
      due(c, r, "confirmed", line(s.smallCase(), "4"), line(s.largePack(), "1"));
      due(c, r, "confirmed", line(s.smallPack(), "1"), line(s.putoPack(), "7"));
      due(c, r, "placed", line(s.smallPack(), "480"));
      due(c, r, "cancelled", line(s.smallPack(), "480"));
    }
    var s = r.shop();
    day()
        .body("lines.variantId", contains(i(s.small()), i(s.large()), i(s.plain())))
        .body("lines.quantity", contains(97, 1, 7))
        .body("lines.recipe", contains(true, true, false))
        .body("lines.onHand", contains(12, 5, null))
        .body("lines.expired", contains(4, 0, null))
        .body("unconfirmedCount", is(1))
        .body(
            "ingredients[0].keySet()",
            containsInAnyOrder(
                "variantId",
                "productId",
                "productName",
                "variantLabel",
                "unit",
                "needed",
                "onHand",
                "expired",
                "shortBy"))
        .body(
            "ingredients.variantId",
            contains(
                i(r.pork().variant()),
                i(r.sugar().variant()),
                i(r.casing().variant()),
                i(r.vinegar().variant())))
        .body("ingredients[0].productId", is(i(r.pork().product())))
        .body("ingredients.productName", contains("Pork", "Sugar", "Casing", "Vinegar"))
        .body("ingredients.variantLabel", contains("", "", "", ""))
        .body("ingredients.unit", contains("Kilo", "Kilo", "pc", "Kilo"))
        // 97 x 10 / 48 and 1 / 3 are 20.2083 and 0.3333: rounded apart they would be 20.541.
        .body("ingredients.needed", contains(20.542f, 3.031f, 102, 0.033f))
        .body("ingredients.onHand", contains(25, 2, -3, null))
        .body("ingredients.expired", contains(0, 0, 0, null))
        .body("ingredients.shortBy", contains(0, 1.031f, 105, null));
  }

  // Plan PI13, A25
  @Test
  @TestSecurity(
      user = "run-no-ingredient",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "run-no-ingredient")})
  void aDayWithNothingToMakeByARecipeNeedsNothing() throws SQLException {
    RecipeShop r;
    try (Connection c = source.getConnection()) {
      r = RecipeShop.make(c, "run-no-ingredient");
      r.tocino(c);
    }
    day().body("lines", empty()).body("ingredients", empty());
    try (Connection c = source.getConnection()) {
      due(c, r, "confirmed", line(r.shop().putoPack(), "7"));
    }
    day().body("lines.recipe", contains(false)).body("ingredients", empty());
  }

  // Plan PI13, A25, on PI9's decision 22: a row in a unit the product no longer has.
  @Test
  @TestSecurity(
      user = "run-parted-recipe",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "run-parted-recipe")})
  void whatWasOrderedInKgIsNotMadeByTheRecipeOfThePacks() throws SQLException {
    RecipeShop r;
    try (Connection c = source.getConnection()) {
      r = RecipeShop.make(c, "run-parted-recipe");
      r.tocino(c);
      StockShop.track(c, r.shop().small(), "12");
      due(c, r, "confirmed", line(r.shop().smallPack(), "2"));
      TestSql.execute(
          c,
          "UPDATE order_line SET fractional = true, base_unit_name = 'kg' WHERE tenant_id = ?",
          r.tenant());
      due(c, r, "confirmed", line(r.shop().smallPack(), "48"));
    }
    day()
        .body("lines.unit", contains("Pack", "kg"))
        .body("lines.quantity", contains(48, 2))
        .body("lines.recipe", contains(true, false))
        .body("lines.onHand", contains(12, null))
        .body("lines.expired", contains(0, null))
        .body("ingredients.needed", contains(10, 1.5f, 50));
  }

  // Plan PI13, A26
  @Test
  @TestSecurity(
      user = "run-loop",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "run-loop")})
  void twoRecipesOfEachOtherAreOneLevelDeep() throws SQLException {
    RecipeShop r;
    try (Connection c = source.getConnection()) {
      r = RecipeShop.make(c, "run-loop");
      var s = r.shop();
      RecipeShop.recipe(c, s.small(), "48", part(r.pork().variant(), "10"), part(s.plain(), "2"));
      RecipeShop.recipe(c, s.plain(), "2", part(r.pork().variant(), "10"), part(s.small(), "1"));
      due(c, r, "confirmed", line(s.smallPack(), "48"));
    }
    day()
        .body("ingredients.productName", contains("Puto", "Pork"))
        .body("ingredients.needed", contains(2, 10));
  }

  // Plan PI13, A27
  @Test
  @TestSecurity(
      user = "run-expired",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "run-expired")})
  void whatIsExpiredOnTheDayOfTheClockCoversNothing() throws SQLException {
    RecipeShop r;
    try (Connection c = source.getConnection()) {
      r = RecipeShop.make(c, "run-expired");
      long pork = r.pork().variant();
      RecipeShop.recipe(c, r.shop().small(), "48", part(pork, "10"));
      StockShop.track(c, pork, "10");
      StockShop.lots(c, r.pork().product());
      StockShop.lot(c, pork, "B7", DAY.minusDays(1).toString(), "4");
      StockShop.lot(c, pork, "A1", DAY.toString(), "5");
      due(c, r, "confirmed", line(r.shop().smallCase(), "4"));
    }
    day()
        .body("ingredients.needed", contains(20))
        .body("ingredients.onHand", contains(19))
        .body("ingredients.expired", contains(4))
        .body("ingredients.shortBy", contains(5));
  }

  private static void recorded(String body) {
    ProductionApi.record(body).then().statusCode(201);
  }

  // Plan PI13, B36
  @Test
  @TestSecurity(
      user = "run-made",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "run-made")})
  void whatWasMadeForTheDayIsTakenOffWhatIsLeftToMakeAndOffWhatThatTakes() throws SQLException {
    RecipeShop r;
    try (Connection c = source.getConnection()) {
      r = RecipeShop.make(c, "run-made");
      r.tocino(c);
      StockShop.track(c, r.pork().variant(), "7");
      due(c, r, "confirmed", line(r.shop().smallCase(), "4"), line(r.shop().putoPack(), "7"));
    }
    var s = r.shop();
    long small = s.small();
    day()
        .body(
            "lines[0].keySet()",
            containsInAnyOrder(
                "productId",
                "productName",
                "variantId",
                "variantLabel",
                "unit",
                "quantity",
                "made",
                "left",
                "orderCount",
                "recipe",
                "onHand",
                "expired"))
        .body("lines.made", contains(0, 0))
        .body("lines.left", contains(96, 7))
        .body("ingredients.needed", contains(20, 3, 100));

    recorded(madeFor(DAY, made(small, "60")));
    day()
        .body("lines.quantity", contains(96, 7))
        .body("lines.made", contains(60, 0))
        .body("lines.left", contains(36, 7))
        .body("ingredients.productName", contains("Pork", "Sugar", "Casing"))
        .body("ingredients.needed", contains(7.5f, 1.125f, 38))
        .body("ingredients[0].shortBy", is(0.5f));

    // None of these was made for the day of the 250 g.
    recorded(made(small, "11"));
    recorded(madeFor(DAY.plusDays(1), made(small, "11")));
    recorded(madeFor(DAY.minusDays(1), made(small, "11")));
    recorded(madeFor(DAY, made(s.large(), "11")));
    day().body("lines.made", contains(60, 0)).body("lines.left", contains(36, 7));

    // More than was asked for leaves nothing to make, not less than nothing.
    recorded(madeFor(DAY, made(small, "40")));
    day()
        .body("lines.made", contains(100, 0))
        .body("lines.left", contains(0, 7))
        .body("lines.recipe", contains(true, false))
        .body("ingredients", empty());
  }

  // Plan PI13, B36, on PI9's decision 22
  @Test
  @TestSecurity(
      user = "run-made-parted",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "run-made-parted")})
  void nothingIsSaidToBeMadeOfWhatWasOrderedInAUnitTheProductNoLongerHas() throws SQLException {
    RecipeShop r;
    try (Connection c = source.getConnection()) {
      r = RecipeShop.make(c, "run-made-parted");
      due(c, r, "confirmed", line(r.shop().smallPack(), "2"));
      TestSql.execute(
          c,
          "UPDATE order_line SET fractional = true, base_unit_name = 'kg' WHERE tenant_id = ?",
          r.tenant());
      due(c, r, "confirmed", line(r.shop().smallPack(), "48"));
    }
    recorded(madeFor(DAY, made(r.shop().small(), "5")));
    day()
        .body("lines.unit", contains("Pack", "kg"))
        .body("lines.made", contains(5, null))
        .body("lines.left", contains(43, null));
  }

  // Plan PI15, A-P1: what Cebu made too much of leaves Main all it has to make.
  @Test
  @TestSecurity(
      user = "run-branches",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "run-branches")})
  void theDayOfTwoBranchesAddsUpWhatEachHasLeftToMakeAndSaysNothingOfStock()
      throws SQLException {
    RecipeShop r;
    long cebu;
    try (Connection c = source.getConnection()) {
      r = RecipeShop.make(c, "run-branches");
      var s = r.shop();
      RecipeShop.recipe(c, s.small(), "10", part(r.pork().variant(), "2"));
      StockShop.track(c, r.pork().variant(), "1");
      cebu = BranchFixtures.cebu(c, r.tenant());
      due(c, r, "confirmed", line(s.smallPack(), "10"));
      BranchFixtures.move(c, s.rosa(), cebu);
      due(c, r, "confirmed", line(s.smallPack(), "10"), line(s.putoPack(), "3"));
      due(c, r, "placed", line(s.smallPack(), "4"));
      for (String made : new String[] {"9", "6"})
        RecipeShop.runFor(
            c, cebu, DAY.toString(), s.small(), AuditRows.owner(c, r.tenant()), made);
    }
    day()
        .body("lines.variantId", contains(i(r.shop().small()), i(r.shop().plain())))
        .body("lines.quantity", contains(20, 3))
        .body("lines.orderCount", contains(2, 1))
        .body("lines.made", contains(15, 0))
        .body("lines.left", contains(10, 3))
        .body("lines.recipe", contains(true, false))
        .body("lines.onHand", contains(nullValue(), nullValue()))
        .body("lines.expired", contains(nullValue(), nullValue()))
        .body("ingredients.needed", contains(2))
        .body("ingredients.onHand", contains(nullValue()))
        .body("ingredients.expired", contains(nullValue()))
        .body("ingredients.shortBy", contains(nullValue()))
        .body("unconfirmedCount", is(1));

    // With Cebu closed the goods are Main's, and what was made there still counts.
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE branch SET active = false WHERE id = ?", cebu);
    }
    day()
        .body("lines.made", contains(15, 0))
        .body("lines.left", contains(10, 3))
        .body("lines.onHand", contains(is(0), nullValue()))
        .body("ingredients.onHand", contains(1))
        .body("ingredients.shortBy", contains(1));
  }

  // Plan PI15, B-PR1
  @Test
  @TestSecurity(
      user = "run-of-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "run-of-branch")})
  void theDayOfOneBranchIsWhatItHasToMakeFromItsOwnGoods() throws SQLException {
    RecipeShop r;
    long main;
    long cebu;
    try (Connection c = source.getConnection()) {
      r = RecipeShop.make(c, "run-of-branch");
      var s = r.shop();
      long pork = r.pork().variant();
      RecipeShop.recipe(c, s.small(), "10", part(pork, "5"));
      main = BranchFixtures.first(c, r.tenant());
      cebu = BranchFixtures.cebu(c, r.tenant());
      BranchFixtures.stock(c, main, s.small(), "2");
      BranchFixtures.stock(c, cebu, pork, "20");
      StockShop.lots(c, r.pork().product());
      StockShop.lotAt(c, BranchFixtures.level(c, cebu, pork), "B7", "2027-02-13", "6");
      due(c, r, "confirmed", line(s.smallPack(), "10"));
      BranchFixtures.move(c, s.rosa(), cebu);
      due(c, r, "confirmed", line(s.smallPack(), "8"), line(s.putoPack(), "3"));
      due(c, r, "placed", line(s.smallPack(), "4"));
      RecipeShop.runFor(
          c, cebu, DAY.toString(), s.small(), AuditRows.owner(c, r.tenant()), "5");
    }
    day("&branchId=" + main)
        .body("lines.variantId", contains(i(r.shop().small())))
        .body("lines.quantity", contains(10))
        .body("lines.orderCount", contains(1))
        .body("lines.made", contains(0))
        .body("lines.left", contains(10))
        .body("lines.onHand", contains(2))
        .body("lines.expired", contains(0))
        .body("ingredients.needed", contains(5))
        .body("ingredients.onHand", contains(0))
        .body("ingredients.expired", contains(0))
        .body("ingredients.shortBy", contains(5))
        .body("unconfirmedCount", is(0));
    day("&branchId=" + cebu)
        .body("lines.variantId", contains(i(r.shop().small()), i(r.shop().plain())))
        .body("lines.quantity", contains(8, 3))
        .body("lines.orderCount", contains(1, 1))
        .body("lines.made", contains(5, 0))
        .body("lines.left", contains(3, 3))
        .body("lines.onHand", contains(is(0), nullValue()))
        .body("ingredients.needed", contains(1.5f))
        .body("ingredients.onHand", contains(26))
        .body("ingredients.expired", contains(6))
        .body("ingredients.shortBy", contains(0))
        .body("unconfirmedCount", is(1));
  }
}
