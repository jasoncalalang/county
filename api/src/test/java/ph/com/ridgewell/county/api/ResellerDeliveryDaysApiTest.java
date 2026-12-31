package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Array;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.api.DiscrepancyFixtures.Shop;

/**
 * A reseller's delivery days (plan PI7, R1 and R2): the owner limits a reseller to some of the
 * business's delivery days; staff see them on the list; the reseller's other saves leave them.
 */
@QuarkusTest
class ResellerDeliveryDaysApiTest {
  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private Shop shop(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return DiscrepancyFixtures.shop(c, subject);
    }
  }

  static Response saveDays(long reseller, String days) {
    return ClockFixtures.json()
        .body("{\"deliveryDays\":" + days + "}")
        .put("/api/resellers/" + reseller + "/delivery-days");
  }

  private List<Integer> stored(long reseller) throws SQLException {
    try (Connection c = source.getConnection()) {
      var days =
          (Integer[])
              ((Array) TestSql.one(c, "SELECT delivery_days AS d FROM reseller WHERE id = ?", reseller)
                      .get("d"))
                  .getArray();
      return Arrays.asList(days);
    }
  }

  private static List<Integer> listed(String name) {
    return given()
        .basePath("")
        .get("/api/resellers")
        .then()
        .statusCode(200)
        .extract()
        .jsonPath()
        .getList("items.find { it.name == '" + name + "' }.deliveryDays", Integer.class);
  }

  // R1
  @Test
  @TestSecurity(
      user = "reseller-days",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "reseller-days")})
  void theOwnerSavesAResellersDaysSortedAndTheirNextOrderFollowsThem() throws SQLException {
    var s = shop("reseller-days");
    clock.pin(manila("2026-11-16T10:00:00"));
    assertEquals(List.of(), listed("Rosa"));

    saveDays(s.rosa(), "[5, 2]")
        .then()
        .statusCode(200)
        .body("id", is((int) s.rosa()))
        .body("name", is("Rosa"))
        .body("deliveryDays", contains(2, 5));
    assertEquals(List.of(2, 5), listed("Rosa"));
    assertEquals(List.of(), listed("Ben"));
    assertEquals("2026-11-17", ClockFixtures.place(s).getString("deliveryDate"));

    saveDays(s.rosa(), "[5]").then().statusCode(200).body("deliveryDays", contains(5));
    assertEquals("2026-11-20", ClockFixtures.place(s).getString("deliveryDate"));

    ClockFixtures.json()
        .body("{\"name\":\"Rosa Cruz\",\"mobile\":\"+639171234567\",\"deliveryDays\":[3]}")
        .put("/api/resellers/" + s.rosa())
        .then()
        .statusCode(200)
        .body("deliveryDays", contains(5));
    var created =
        ClockFixtures.json()
            .body("{\"name\":\"Lito\",\"mobile\":\"+639171234569\",\"deliveryDays\":[3]}")
            .post("/api/resellers")
            .then()
            .statusCode(201)
            .body("deliveryDays", empty())
            .extract()
            .jsonPath()
            .getLong("id");
    assertEquals(List.of(), stored(created));
    assertEquals(List.of(5), stored(s.rosa()));

    saveDays(s.rosa(), "[]").then().statusCode(200).body("deliveryDays", empty());
    assertEquals(List.of(), stored(s.rosa()));
  }

  // R1
  @Test
  @TestSecurity(
      user = "reseller-days-staff",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "reseller-days-staff")})
  void staffSeeAResellersDaysOnTheList() throws SQLException {
    try (Connection c = source.getConnection()) {
      var s = DiscrepancyFixtures.shop(c, "reseller-days-staff-owner");
      TestOwners.addStaff(c, s.tenant(), "reseller-days-staff");
      CalendarFixtures.resellerDays(c, s.rosa(), "{2,5}");
    }
    assertEquals(List.of(2, 5), listed("Rosa"));
    assertEquals(List.of(), listed("Ben"));
  }

  // R2
  @Test
  @TestSecurity(
      user = "reseller-days-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "reseller-days-refused")})
  void daysOutsideTheBusinessesOrNotWeekdaysAreRefusedOnDeliveryDaysAndNothingIsSaved()
      throws SQLException {
    var s = shop("reseller-days-refused");
    try (Connection c = source.getConnection()) {
      TestSql.execute(c, "UPDATE branch SET delivery_days = '{1,2,3,4,5}' WHERE tenant_id = ?", s.tenant());
    }
    saveDays(s.rosa(), "[2]").then().statusCode(200);

    for (String days : new String[] {"null", "[0]", "[8]", "[2,null]", "[6]", "[2,7]"}) {
      saveDays(s.rosa(), days)
          .then()
          .statusCode(422)
          .contentType("application/problem+json")
          .body("errors", hasKey("deliveryDays"))
          .body("errors.size()", is(1));
    }
    ClockFixtures.json()
        .body("{}")
        .put("/api/resellers/" + s.rosa() + "/delivery-days")
        .then()
        .statusCode(422)
        .body("errors", hasKey("deliveryDays"));
    saveDays(s.rosa(), "[6]").then().body("errors.deliveryDays", is("Choose from the days you deliver"));
    saveDays(999_999_999L, "[2]").then().statusCode(404).body("detail", is("Not found"));
    assertEquals(List.of(2), stored(s.rosa()));
  }

  // Plan PI15, A-C1
  @Test
  @TestSecurity(
      user = "reseller-days-branch",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "reseller-days-branch")})
  void theDaysToChooseFromAreTheBranches() throws SQLException {
    var s = shop("reseller-days-branch");
    try (Connection c = source.getConnection()) {
      BranchFixtures.calendar(c, BranchFixtures.first(c, s.tenant()), "16:00", "{1,2,3,4,5}");
    }
    saveDays(s.rosa(), "[2]").then().statusCode(200);
    saveDays(s.rosa(), "[6]")
        .then()
        .statusCode(422)
        .body("errors.deliveryDays", is("Choose from the days you deliver"));
    assertEquals(List.of(2), stored(s.rosa()));
  }
}
