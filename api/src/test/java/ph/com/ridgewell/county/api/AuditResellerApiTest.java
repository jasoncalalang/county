package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ph.com.ridgewell.county.TestClock.manila;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;

/**
 * What the reseller changes record (plan PI6, R1 to R4, P1): who added, edited, blocked, unblocked
 * or reissued, and never the reseller's name, mobile or link.
 */
@QuarkusTest
class AuditResellerApiTest {
  private static final Instant AT = manila("2026-12-23T11:30:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private static RequestSpecification api() {
    return given().basePath("").contentType("application/json");
  }

  /** A business whose owner is {@code ownerSubject}, and, if given, a staff member; ids. */
  record Team(DiscrepancyFixtures.Shop shop, long owner, long staff) {}

  private Team team(String ownerSubject, String staffSubject) throws SQLException {
    try (Connection c = source.getConnection()) {
      var shop = DiscrepancyFixtures.shop(c, ownerSubject);
      long staff = staffSubject == null ? 0 : TestOwners.addStaff(c, shop.tenant(), staffSubject);
      return new Team(shop, AuditRows.owner(c, shop.tenant()), staff);
    }
  }

  private List<Map<String, Object>> entries(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.entries(c, tenant);
    }
  }

  private List<String> actions(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.actions(c, tenant);
    }
  }

  private List<String> changes(Map<String, Object> entry) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.changes(c, TestSql.id(entry));
    }
  }

  private String token(long reseller) throws SQLException {
    try (Connection c = source.getConnection()) {
      return (String) TestSql.one(c, "SELECT token FROM reseller WHERE id = ?", reseller).get("token");
    }
  }

  private static String reseller(String name, String mobile) {
    return "{\"name\":\"" + name + "\",\"mobile\":\"" + mobile + "\"}";
  }

  private static Response reissue(long reseller) {
    return api().post("/api/resellers/" + reseller + "/reissue-link");
  }

  @Test
  @TestSecurity(
      user = "audit-reseller-created-staff",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-reseller-created-staff")})
  void aStaffMembersNewResellerIsRecordedAsTheirsWithNoChange() throws SQLException {
    var team = team("audit-reseller-created-owner", "audit-reseller-created-staff");
    clock.pin(AT);
    long id =
        api()
            .body(reseller("Marisol", "09175550101"))
            .post("/api/resellers")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    var entries = entries(team.shop().tenant());
    assertEquals(1, entries.size());
    var entry = entries.getFirst();
    assertEquals("reseller_created", entry.get("action"));
    assertEquals(team.staff(), AuditRows.id(entry, "actor_user_id"));
    assertEquals(id, AuditRows.id(entry, "reseller_id"));
    assertEquals(AT, AuditCatalogApiTest.at(entry));
    assertEquals(List.of(), changes(entry));

    // A refused one is not recorded.
    api().body(reseller("Marisol", "12345")).post("/api/resellers").then().statusCode(422);
    api().body(reseller("Again", "09175550101")).post("/api/resellers").then().statusCode(409);
    assertEquals(1, entries(team.shop().tenant()).size());
  }

  @Test
  @TestSecurity(
      user = "audit-reseller-updated",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-reseller-updated")})
  void anEditRecordsWhetherTheNameAndMobileChangedAndNeverTheirValues() throws SQLException {
    var team = team("audit-reseller-updated", null);
    long rosa = team.shop().rosa();
    String put = "/api/resellers/" + rosa;
    api().body(reseller("Rosa Cruz", "+639171234567")).put(put).then().statusCode(200);
    api().body(reseller("Rosa Cruz", "09181234567")).put(put).then().statusCode(200);
    api().body(reseller("Rosa", "+639191234567")).put(put).then().statusCode(200);
    // The same values, the mobile written another way, and a name with padding change nothing.
    api().body(reseller(" Rosa ", "09191234567")).put(put).then().statusCode(200);
    api().body(reseller("Rosa", "not a mobile")).put(put).then().statusCode(422);
    api().body(reseller("Rosa", "+639171234568")).put(put).then().statusCode(409);
    var entries = entries(team.shop().tenant());
    assertEquals(
        List.of("reseller_updated", "reseller_updated", "reseller_updated"),
        actions(team.shop().tenant()));
    for (var entry : entries) {
      assertEquals(rosa, AuditRows.id(entry, "reseller_id"));
      assertEquals(team.owner(), AuditRows.id(entry, "actor_user_id"));
    }
    assertEquals(List.of("reseller_name null -> null"), changes(entries.get(0)));
    assertEquals(List.of("reseller_mobile null -> null"), changes(entries.get(1)));
    assertEquals(
        List.of("reseller_name null -> null", "reseller_mobile null -> null"),
        changes(entries.get(2)));
  }

  @Test
  @TestSecurity(
      user = "audit-reseller-block",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-reseller-block")})
  void blockAndUnblockEachRecordOneAndAMoveToTheSameStatusNone() throws SQLException {
    var team = team("audit-reseller-block", null);
    long rosa = team.shop().rosa();
    api().post("/api/resellers/" + rosa + "/unblock").then().statusCode(200);
    api().post("/api/resellers/" + rosa + "/block").then().statusCode(200);
    api().post("/api/resellers/" + rosa + "/block").then().statusCode(200);
    api().post("/api/resellers/" + rosa + "/unblock").then().statusCode(200);
    api().post("/api/resellers/" + rosa + "/unblock").then().statusCode(200);
    api().post("/api/resellers/" + Long.MAX_VALUE + "/block").then().statusCode(404);
    assertEquals(
        List.of("reseller_blocked", "reseller_unblocked"), actions(team.shop().tenant()));
    for (var entry : entries(team.shop().tenant())) {
      assertEquals(rosa, AuditRows.id(entry, "reseller_id"));
      assertEquals(List.of(), changes(entry));
    }
  }

  @Test
  @TestSecurity(
      user = "audit-reseller-reissue-staff",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-reseller-reissue-staff")})
  void eachReissueByAStaffMemberIsRecordedAsTheirs() throws SQLException {
    var team = team("audit-reseller-reissue-owner", "audit-reseller-reissue-staff");
    for (int i = 0; i < 3; i++) reissue(team.shop().rosa()).then().statusCode(200);
    reissue(Long.MAX_VALUE).then().statusCode(404);
    var entries = entries(team.shop().tenant());
    assertEquals(
        List.of("reseller_link_reissued", "reseller_link_reissued", "reseller_link_reissued"),
        actions(team.shop().tenant()));
    for (var entry : entries) {
      assertEquals(team.staff(), AuditRows.id(entry, "actor_user_id"));
      assertEquals(team.shop().rosa(), AuditRows.id(entry, "reseller_id"));
      assertEquals(List.of(), changes(entry));
    }
  }

  @Test
  @TestSecurity(
      user = "audit-reseller-private",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-reseller-private")})
  void theLogHoldsNoNameMobileOrLinkOfTheReseller() throws SQLException {
    var team = team("audit-reseller-private", null);
    List<String> secrets = new ArrayList<>();
    long id =
        api()
            .body(reseller("Marisol Dimaculangan", "09175550123"))
            .post("/api/resellers")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
            .getLong("id");
    secrets.add(token(id));
    api()
        .body(reseller("Marisol D. Reyes", "09185550456"))
        .put("/api/resellers/" + id)
        .then()
        .statusCode(200);
    api().post("/api/resellers/" + id + "/block").then().statusCode(200);
    api().post("/api/resellers/" + id + "/unblock").then().statusCode(200);
    reissue(id).then().statusCode(200);
    secrets.add(token(id));
    reissue(id).then().statusCode(200);
    secrets.add(token(id));
    assertEquals(6, entries(team.shop().tenant()).size());

    for (String name : List.of("Marisol", "Dimaculangan", "Reyes")) secrets.add(name);
    for (String mobile : List.of("5550123", "5550456")) secrets.add(mobile);
    try (Connection c = source.getConnection()) {
      var stored =
          TestSql.rows(
              c,
              "SELECT e.action, c.field, c.from_value, c.to_value FROM audit_entry e"
                  + " LEFT JOIN audit_change c ON c.entry_id = e.id WHERE e.tenant_id = ?",
              team.shop().tenant());
      for (var row : stored)
        for (Object value : row.values())
          for (String secret : secrets)
            assertTrue(
                value == null || !value.toString().toLowerCase().contains(secret.toLowerCase()),
                "the log holds " + secret);
    }
  }
}
