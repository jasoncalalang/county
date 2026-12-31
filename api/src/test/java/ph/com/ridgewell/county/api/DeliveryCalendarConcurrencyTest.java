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
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.api.DiscrepancyFixtures.Shop;

/**
 * The calendar against concurrent requests (plan PI7, K1 to K7): a placement reads the calendar
 * after it holds the business row, on the clock read after its last lock, so it sees every
 * committed save and no other; each save waits for the row it locks and works from what the holder
 * committed. Holders lock as the application does, {@code FOR NO KEY UPDATE}.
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

  /**
   * What answers a request that starts on Monday at 10:00 and waits for the business row, while its
   * holder moves the first branch from every day to Thursdays with a cut-off of 09:00.
   */
  private Response whileThursdaysAreSaved(Shop s, Supplier<Response> request) throws Exception {
    clock.pin(manila(MONDAY));
    BlockedRequest.Held savingThursdays =
        holder -> {
          TestSql.rows(holder, "SELECT id FROM business WHERE id = ? FOR NO KEY UPDATE", s.tenant());
          BranchFixtures.calendar(
              holder, BranchFixtures.first(holder, s.tenant()), "09:00", "{4}");
        };
    return BlockedRequest.whileHeld(source, savingThursdays, true, request);
  }

  // Plan PI15, 3.4: the row of the branch is read under the lock of the business, as K1's days are.
  @Test
  void aPlacementThatWaitedForTheBusinessIsDatedByTheBranchAsSaved() throws Exception {
    var s = shop("calendar-branch-place");
    var response = whileThursdaysAreSaved(s, placement(s));
    assertEquals(201, response.statusCode());
    assertEquals("2026-11-19", response.jsonPath().getString("deliveryDate"));
  }

  @Test
  void anAcceptanceThatWaitedForTheBusinessIsDatedByTheBranchAsSaved() throws Exception {
    var s = shop("calendar-branch-accept");
    long quote;
    try (Connection c = source.getConnection()) {
      quote = ClockFixtures.quote(c, s, 1, "sent", "2026-11-30");
    }
    var response =
        whileThursdaysAreSaved(
            s,
            () ->
                ClockFixtures.json()
                    .body(Map.of("idempotencyKey", UUID.randomUUID().toString()))
                    .post("/api/order/" + s.rosaToken() + "/quotes/" + quote + "/accept"));
    assertEquals(201, response.statusCode());
    assertEquals("2026-11-19", response.jsonPath().getString("deliveryDate"));
  }

  @Test
  @TestSecurity(
      user = "calendar-branch-quote",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-branch-quote")})
  void aQuoteThatWaitedForTheBusinessIsDatedByTheBranchAsSaved() throws Exception {
    var s = shop("calendar-branch-quote");
    var response =
        whileThursdaysAreSaved(
            s,
            () ->
                ClockFixtures.json()
                    .body(
                        "{\"resellerId\":"
                            + s.rosa()
                            + ",\"lines\":[{"
                            + CatalogFixtures.baseOf(s.ham())
                            + ",\"quantity\":10}],\"expiresOn\":\"2026-11-30\"}")
                    .post("/api/quotes"));
    assertEquals(201, response.statusCode());
    assertEquals("2026-11-19", response.jsonPath().getString("deliveryDate"));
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

  private List<String> audited(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.changes(c, TestSql.id(AuditRows.only(c, tenant)));
    }
  }

  // K5
  @Test
  @TestSecurity(
      user = "calendar-k5",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-k5")})
  void aCutoffSaveWaitsForTheBusinessAndReplacesWhatTheHolderCommitted() throws Exception {
    var s = shop("calendar-k5");
    clock.pin(manila(MONDAY));
    BlockedRequest.Held settingFriday =
        holder -> {
          TestSql.rows(holder, "SELECT id FROM business WHERE id = ? FOR NO KEY UPDATE", s.tenant());
          CalendarFixtures.cutoff(holder, s.tenant(), 5, "11:00");
        };
    var response =
        BlockedRequest.whileHeld(
            source,
            settingFriday,
            true,
            () -> DeliveryCalendarApiTest.saveCutoffs(DeliveryCalendarApiTest.cutoffs("5=12:00")));
    assertEquals(200, response.statusCode());
    assertEquals(List.of("12:00:00"), response.jsonPath().getList("cutoffs.cutoff"));
    assertEquals(List.of("day_cutoffs 5=11:00 -> 5=12:00"), audited(s.tenant()));
  }

  // K6
  @Test
  @TestSecurity(
      user = "calendar-k6",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-k6")})
  void removingADayWaitsForTheBusinessAndRemovesTheDayTheHolderClosed() throws Exception {
    var s = shop("calendar-k6");
    clock.pin(manila(MONDAY));
    var response =
        BlockedRequest.whileHeld(
            source, closingTuesday(s), true, () -> DeliveryCalendarApiTest.openDay("2026-11-17"));
    assertEquals(204, response.statusCode());
    try (Connection c = source.getConnection()) {
      assertEquals(
          List.of(),
          TestSql.rows(c, "SELECT id FROM delivery_blackout WHERE tenant_id = ?", s.tenant()));
    }
    assertEquals(List.of("blackout_date 2026-11-17 -> null"), audited(s.tenant()));
  }

  // K7
  @Test
  @TestSecurity(
      user = "calendar-k7",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-k7")})
  void aSaveOfAResellersDaysWaitsForItsRowAndRecordsTheDaysTheHolderCommitted()
      throws Exception {
    var s = shop("calendar-k7");
    clock.pin(manila(MONDAY));
    BlockedRequest.Held settingRosasDays =
        holder -> {
          TestSql.rows(holder, "SELECT id FROM reseller WHERE id = ? FOR NO KEY UPDATE", s.rosa());
          CalendarFixtures.resellerDays(holder, s.rosa(), "{3}");
        };
    var response =
        BlockedRequest.whileHeld(
            source,
            settingRosasDays,
            true,
            () -> ResellerDeliveryDaysApiTest.saveDays(s.rosa(), "[5,2]"));
    assertEquals(200, response.statusCode());
    assertEquals(List.of(2, 5), response.jsonPath().getList("deliveryDays"));
    assertEquals(List.of("delivery_days 3 -> 2,5"), audited(s.tenant()));
  }
}
