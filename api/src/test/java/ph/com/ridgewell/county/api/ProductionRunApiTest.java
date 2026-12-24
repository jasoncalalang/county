package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static ph.com.ridgewell.county.api.DiscrepancyFixtures.ham;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;

/**
 * The production run counts confirmed orders and reports placed ones as still unconfirmed;
 * delivered and cancelled orders belong to neither, and neither do another business's.
 */
@QuarkusTest
class ProductionRunApiTest {
  @Inject AgroalDataSource source;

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
}
