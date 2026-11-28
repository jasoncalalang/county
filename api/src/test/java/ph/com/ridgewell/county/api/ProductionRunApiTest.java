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
}
