package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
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
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/** What the audit log keeps of a change to a unit, or of a product's unit (plan PI9, AU1, AU3). */
@QuarkusTest
class AuditUnitApiTest {
  private static final Instant AT = manila("2026-12-24T10:15:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private long business(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestOwners.createBusiness(c, subject);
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

  private static long create(String name, boolean fractional) {
    return UnitApiTest.create(UnitApiTest.unit(name, fractional))
        .then()
        .statusCode(201)
        .extract()
        .jsonPath()
        .getLong("id");
  }

  @Test
  @TestSecurity(
      user = "audit-unit-created",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-unit-created")})
  void aNewUnitIsRecordedWithItsThreeValuesAndListedWithItsName() throws SQLException {
    long tenant = business("audit-unit-created");
    clock.pin(AT);
    long tray = create("Tray", false);
    var entries = entries(tenant);
    assertEquals(1, entries.size());
    var entry = entries.getFirst();
    assertEquals("unit_created", entry.get("action"));
    assertEquals(tray, AuditRows.id(entry, "unit_id"));
    assertEquals(AT, AuditRows.instant(entry.get("at")));
    try (Connection c = source.getConnection()) {
      assertEquals(AuditRows.owner(c, tenant), AuditRows.id(entry, "actor_user_id"));
    }
    assertEquals(
        List.of("name null -> Tray", "fractional null -> false", "active null -> true"),
        changes(entry));
    given()
        .basePath("")
        .get("/api/audit-log?area=catalog")
        .then()
        .statusCode(200)
        .body("items.action", contains("unit_created"))
        .body("items[0].unitName", is("Tray"))
        .body("items[0].productName", nullValue())
        .body("items[0].changes.field", contains("name", "fractional", "active"));
  }

  @Test
  @TestSecurity(
      user = "audit-unit-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-unit-refused")})
  void aRefusedUnitIsNotRecorded() throws SQLException {
    long tenant = business("audit-unit-refused");
    UnitApiTest.create(UnitApiTest.unit("PACK", false)).then().statusCode(409);
    UnitApiTest.create(UnitApiTest.unit("  ", false)).then().statusCode(422);
    assertEquals(List.of(), entries(tenant));
  }
}
