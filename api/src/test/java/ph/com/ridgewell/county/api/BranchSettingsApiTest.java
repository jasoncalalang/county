package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/**
 * The settings are those of the business's first branch (plan PI15, A-S1): a save writes it and,
 * for the release before branches, the business's own columns, and every date is the branch's.
 */
@QuarkusTest
class BranchSettingsApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  /** A shop whose branch closes at 09:00 for Tuesday and Thursday; its business says otherwise. */
  private DiscrepancyFixtures.Shop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = DiscrepancyFixtures.shop(c, subject);
      BranchFixtures.calendar(c, BranchFixtures.first(c, s.tenant()), "09:00", "{2,4}");
      return s;
    }
  }

  @Test
  @TestSecurity(
      user = "branch-settings-save",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-settings-save")})
  void aSaveWritesTheBranchAndTheColumnsTheReleaseBeforeReads() throws SQLException {
    var s = shop("branch-settings-save");
    ClockFixtures.json()
        .body("{\"name\":\"Shop\",\"cutoff\":\"13:00\",\"deliveryDays\":[1,3]}")
        .put("/api/settings")
        .then()
        .statusCode(200)
        .body("cutoff", is("13:00:00"))
        .body("deliveryDays", contains(1, 3));
    given()
        .basePath("")
        .get("/api/settings")
        .then()
        .body("cutoff", is("13:00:00"))
        .body("deliveryDays", contains(1, 3));
    try (Connection c = source.getConnection()) {
      long first = BranchFixtures.first(c, s.tenant());
      assertEquals("13:00:00 {1,3}", BranchFixtures.calendarOf(c, "branch", first));
      assertEquals("13:00:00 {1,3}", BranchFixtures.calendarOf(c, "business", s.tenant()));
    }
  }

  /** Monday at 10:00 is past 09:00, so not Tuesday; by the business's columns it would be. */
  private static final String MONDAY = "2026-11-16T10:00:00";

  private static final String THURSDAY = "2026-11-19";

  // The second look: a placement numbers itself on the business and writes its columns unchanged,
  // which must not bring them to the branch.
  @Test
  void thePriceListAndAPlacementAreDatedByTheBranchAndSoIsThePriceListAfterIt()
      throws SQLException {
    var s = shop("branch-settings-dates");
    clock.pin(manila(MONDAY));
    var list = ClockFixtures.catalog(s);
    assertEquals(THURSDAY, list.getString("deliveryDate"));
    assertEquals("09:00:00", list.getString("cutoff"));
    assertEquals(THURSDAY, ClockFixtures.place(s).getString("deliveryDate"));
    assertEquals(THURSDAY, ClockFixtures.catalog(s).getString("deliveryDate"));
  }

  @Test
  @TestSecurity(
      user = "branch-settings-quote",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "branch-settings-quote")})
  void aQuotesEstimateAndTheOrderOfItsAcceptanceAreDatedByTheBranch() throws SQLException {
    var s = shop("branch-settings-quote");
    clock.pin(manila(MONDAY));
    int quote =
        SellingUnitQuoteApiTest.create(
                s.rosa(), "{" + CatalogFixtures.baseOf(s.ham()) + ",\"quantity\":1}")
            .then()
            .statusCode(201)
            .body("deliveryDate", is(THURSDAY))
            .extract()
            .path("id");
    given().basePath("").post("/api/quotes/" + quote + "/send").then().statusCode(200);
    ClockFixtures.json()
        .body("{\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}")
        .post("/api/order/" + s.rosaToken() + "/quotes/" + quote + "/accept")
        .then()
        .statusCode(201)
        .body("deliveryDate", is(THURSDAY));
  }
}
