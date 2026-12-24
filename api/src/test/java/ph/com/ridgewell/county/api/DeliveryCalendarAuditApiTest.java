package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static ph.com.ridgewell.county.TestClock.manila;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.api.DiscrepancyFixtures.Shop;

/**
 * What the delivery calendar's saves record in the audit log (plan PI7, AU2): one entry per save
 * that changed a recorded value, in the save's transaction, and none for a save that changed
 * nothing or was refused. A day's note is never recorded.
 */
@QuarkusTest
class DeliveryCalendarAuditApiTest {
  private static final Instant AT = manila("2026-11-16T14:00:00");
  private static final List<String> RECORD_COLUMNS =
      List.of("product_id", "price_tier_id", "reseller_id", "quote_id", "staff_user_id", "invitation_id");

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

  private List<Map<String, Object>> entries(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.entries(c, tenant);
    }
  }

  private List<String> changes(Map<String, Object> entry) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.changes(c, TestSql.id(entry));
    }
  }

  /** An entry of the owner, at the pinned time, about the business itself. */
  private void byTheOwnerAboutTheBusiness(long tenant, Map<String, Object> entry, String action)
      throws SQLException {
    assertEquals(action, entry.get("action"));
    try (Connection c = source.getConnection()) {
      assertEquals(AuditRows.owner(c, tenant), AuditRows.id(entry, "actor_user_id"));
    }
    assertEquals(AT, AuditCatalogApiTest.at(entry));
    for (String column : RECORD_COLUMNS) assertNull(entry.get(column), column);
  }

  /** The transaction ids of an entry, its changes and the rows {@code rowSql} selects as x. */
  private Set<String> writers(Map<String, Object> entry, String rowSql, Object... args)
      throws SQLException {
    try (Connection c = source.getConnection()) {
      Set<String> writers = new TreeSet<>();
      writers.add(
          (String)
              TestSql.one(c, "SELECT xmin::text AS x FROM audit_entry WHERE id = ?", TestSql.id(entry))
                  .get("x"));
      for (var row :
          TestSql.rows(
              c, "SELECT xmin::text AS x FROM audit_change WHERE entry_id = ?", TestSql.id(entry)))
        writers.add((String) row.get("x"));
      for (var row : TestSql.rows(c, rowSql, args)) writers.add((String) row.get("x"));
      return writers;
    }
  }

  // AU2
  @Test
  @TestSecurity(
      user = "calendar-audit-cutoffs",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-audit-cutoffs")})
  void savingCutoffsRecordsWhatChangedAndAnUnchangedOrRefusedSaveNothing() throws SQLException {
    var s = shop("calendar-audit-cutoffs");
    clock.pin(AT);
    String friSat = DeliveryCalendarApiTest.cutoffs("6=12:00", "5=12:00");

    DeliveryCalendarApiTest.saveCutoffs(DeliveryCalendarApiTest.cutoffs()).then().statusCode(200);
    DeliveryCalendarApiTest.saveCutoffs(DeliveryCalendarApiTest.cutoffs("5=25:00"))
        .then()
        .statusCode(422);
    DeliveryCalendarApiTest.saveCutoffs(DeliveryCalendarApiTest.cutoffs("5=12:00", "5=13:00"))
        .then()
        .statusCode(422);
    assertEquals(List.of(), entries(s.tenant()));

    DeliveryCalendarApiTest.saveCutoffs(friSat).then().statusCode(200);
    assertEquals(1, entries(s.tenant()).size());
    var first = entries(s.tenant()).getFirst();
    byTheOwnerAboutTheBusiness(s.tenant(), first, "day_cutoffs_changed");
    assertEquals(List.of("day_cutoffs null -> 5=12:00,6=12:00"), changes(first));
    assertEquals(
        1,
        writers(first, "SELECT xmin::text AS x FROM cutoff_override WHERE tenant_id = ?", s.tenant())
            .size());

    DeliveryCalendarApiTest.saveCutoffs(DeliveryCalendarApiTest.cutoffs("5=12:00", "6=12:00"))
        .then()
        .statusCode(200);
    assertEquals(1, entries(s.tenant()).size());

    DeliveryCalendarApiTest.saveCutoffs(DeliveryCalendarApiTest.cutoffs()).then().statusCode(200);
    var entries = entries(s.tenant());
    assertEquals(2, entries.size());
    byTheOwnerAboutTheBusiness(s.tenant(), entries.get(1), "day_cutoffs_changed");
    assertEquals(List.of("day_cutoffs 5=12:00,6=12:00 -> null"), changes(entries.get(1)));
  }

  /** Every value either audit table holds for the business, to show no note reached them. */
  private List<String> recordedText(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestSql.rows(
              c,
              "SELECT concat_ws(' ', e.action, ch.field, ch.from_value, ch.to_value) AS r"
                  + " FROM audit_entry e LEFT JOIN audit_change ch ON ch.entry_id = e.id"
                  + " WHERE e.tenant_id = ? ORDER BY e.id, ch.id",
              tenant)
          .stream()
          .map(r -> (String) r.get("r"))
          .toList();
    }
  }

  // AU2
  @Test
  @TestSecurity(
      user = "calendar-audit-days",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-audit-days")})
  void addingAndRemovingADayRecordsItsDateAndNeverItsNote() throws SQLException {
    var s = shop("calendar-audit-days");
    clock.pin(AT);

    DeliveryCalendarApiTest.closeDay("2026-11-15", "Too early").then().statusCode(422);
    DeliveryCalendarApiTest.closeDay("not-a-date", "Bad").then().statusCode(422);
    DeliveryCalendarApiTest.openDay("2026-11-17").then().statusCode(404);
    DeliveryCalendarApiTest.openDay("not-a-date").then().statusCode(422);
    assertEquals(List.of(), entries(s.tenant()));

    DeliveryCalendarApiTest.closeDay("2026-11-17", "Secret supplier strike").then().statusCode(200);
    var entries = entries(s.tenant());
    assertEquals(1, entries.size());
    byTheOwnerAboutTheBusiness(s.tenant(), entries.get(0), "delivery_blackout_set");
    assertEquals(List.of("blackout_date null -> 2026-11-17"), changes(entries.get(0)));
    assertEquals(
        1,
        writers(
                entries.get(0),
                "SELECT xmin::text AS x FROM delivery_blackout WHERE tenant_id = ?",
                s.tenant())
            .size());

    DeliveryCalendarApiTest.closeDay("2026-11-17", "Another secret").then().statusCode(200);
    assertEquals(1, entries(s.tenant()).size());

    DeliveryCalendarApiTest.openDay("2026-11-17").then().statusCode(204);
    entries = entries(s.tenant());
    assertEquals(2, entries.size());
    byTheOwnerAboutTheBusiness(s.tenant(), entries.get(1), "delivery_blackout_removed");
    assertEquals(List.of("blackout_date 2026-11-17 -> null"), changes(entries.get(1)));

    assertEquals(
        List.of(
            "delivery_blackout_set blackout_date 2026-11-17",
            "delivery_blackout_removed blackout_date 2026-11-17"),
        recordedText(s.tenant()));
  }

  // AU2
  @Test
  @TestSecurity(
      user = "calendar-audit-reseller-days",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "calendar-audit-reseller-days")})
  void savingAResellersDaysRecordsThemAgainstTheResellerAndAnUnchangedOrRefusedSaveNothing()
      throws SQLException {
    var s = shop("calendar-audit-reseller-days");
    clock.pin(AT);
    ResellerDeliveryDaysApiTest.saveDays(s.rosa(), "[]").then().statusCode(200);
    ResellerDeliveryDaysApiTest.saveDays(s.rosa(), "[8]").then().statusCode(422);
    ResellerDeliveryDaysApiTest.saveDays(999_999_999L, "[2]").then().statusCode(404);
    assertEquals(List.of(), entries(s.tenant()));

    ResellerDeliveryDaysApiTest.saveDays(s.rosa(), "[5,2]").then().statusCode(200);
    ResellerDeliveryDaysApiTest.saveDays(s.rosa(), "[2,5]").then().statusCode(200);
    var entries = entries(s.tenant());
    assertEquals(1, entries.size());
    var entry = entries.get(0);
    assertEquals("reseller_delivery_days_changed", entry.get("action"));
    try (Connection c = source.getConnection()) {
      assertEquals(AuditRows.owner(c, s.tenant()), AuditRows.id(entry, "actor_user_id"));
    }
    assertEquals(AT, AuditCatalogApiTest.at(entry));
    assertEquals(s.rosa(), AuditRows.id(entry, "reseller_id"));
    assertEquals(List.of("delivery_days null -> 2,5"), changes(entry));
    assertEquals(
        1, writers(entry, "SELECT xmin::text AS x FROM reseller WHERE id = ?", s.rosa()).size());
  }
}
