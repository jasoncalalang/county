package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.TestClock.manila;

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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.api.DiscrepancyFixtures.Shop;

/**
 * The calendar against concurrent requests (plan PI7, K1 to K4): a placement reads the calendar
 * after it holds the business row, on the clock read after its last lock, so it sees every
 * committed save and no other. Holders lock as the application does, {@code FOR NO KEY UPDATE}.
 */
@QuarkusTest
class DeliveryCalendarConcurrencyTest {
  private static final String MONDAY = "2026-11-16T10:00:00";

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

  private static Supplier<Response> placement(Shop s) {
    return () ->
        ClockFixtures.json()
            .body(ClockFixtures.placeBody(s, ""))
            .post("/api/order/" + s.rosaToken() + "/orders");
  }

  /** Holds the business row and closes Tue 17, as the owner's save would before it commits. */
  private static BlockedRequest.Held closingTuesday(Shop s) {
    return holder -> {
      TestSql.rows(holder, "SELECT id FROM business WHERE id = ? FOR NO KEY UPDATE", s.tenant());
      CalendarFixtures.closeDay(holder, s.tenant(), "2026-11-17", "");
    };
  }

  // K1
  @Test
  void aPlacementThatWaitedForTheBusinessSeesADayClosedByTheSaveItWaitedFor() throws Exception {
    var committed = shop("calendar-k1-commit");
    clock.pin(manila(MONDAY));
    var after = BlockedRequest.whileHeld(source, closingTuesday(committed), true, placement(committed));
    assertEquals(201, after.statusCode());
    assertEquals("2026-11-18", after.jsonPath().getString("deliveryDate"));

    var rolledBack = shop("calendar-k1-rollback");
    var undone =
        BlockedRequest.whileHeld(source, closingTuesday(rolledBack), false, placement(rolledBack));
    assertEquals(201, undone.statusCode());
    assertEquals("2026-11-17", undone.jsonPath().getString("deliveryDate"));
  }

  // K4
  @Test
  void aPlacementThatArrivesBeforeAWeekdaysCutoffAndGetsTheLockAtItIsDatedAfterIt()
      throws Exception {
    Shop s;
    try (Connection c = source.getConnection()) {
      s = DiscrepancyFixtures.shop(c, "calendar-k4");
      CalendarFixtures.cutoff(c, s.tenant(), 5, "12:00");
    }
    var response =
        BlockedRequest.whileLocked(
            source,
            clock,
            "SELECT id FROM business WHERE id = ? FOR NO KEY UPDATE",
            s.tenant(),
            manila("2026-11-20T11:59:59"),
            manila("2026-11-20T12:00:00"),
            placement(s));
    assertEquals(201, response.statusCode());
    assertEquals("2026-11-22", response.jsonPath().getString("deliveryDate"));
    assertEquals(manila("2026-11-20T12:00:00").toString(), response.jsonPath().getString("placedAt"));
  }

  // K3
  @Test
  void aPlacementThatWaitedForItsResellerSeesTheDaysSavedOnThatRow() throws Exception {
    var s = shop("calendar-k3");
    clock.pin(manila(MONDAY));
    BlockedRequest.Held settingRosasDays =
        holder -> {
          TestSql.rows(holder, "SELECT id FROM reseller WHERE id = ? FOR NO KEY UPDATE", s.rosa());
          CalendarFixtures.resellerDays(holder, s.rosa(), "{3}");
        };
    var response = BlockedRequest.whileHeld(source, settingRosasDays, true, placement(s));
    assertEquals(201, response.statusCode());
    assertEquals("2026-11-18", response.jsonPath().getString("deliveryDate"));
  }

  // K2
  @Test
  @TestSecurity(
      user = "calendar-k2",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-k2")})
  void aSaveOfTheDateAnotherSaveIsClosingWaitsAndRelabelsItsRow() throws Exception {
    var s = shop("calendar-k2");
    clock.pin(manila(MONDAY));
    BlockedRequest.Held closingFirst =
        holder -> {
          TestSql.rows(holder, "SELECT id FROM business WHERE id = ? FOR NO KEY UPDATE", s.tenant());
          CalendarFixtures.closeDay(holder, s.tenant(), "2026-11-18", "First");
        };
    var response =
        BlockedRequest.whileHeld(
            source, closingFirst, true, () -> DeliveryCalendarApiTest.closeDay("2026-11-18", "Second"));
    assertEquals(200, response.statusCode());
    assertEquals(List.of("Second"), response.jsonPath().getList("blackouts.label"));
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of("Second"),
          TestSql.rows(c, "SELECT label FROM delivery_blackout WHERE tenant_id = ?", s.tenant())
              .stream()
              .map(r -> r.get("label"))
              .toList());
    }
  }
}
