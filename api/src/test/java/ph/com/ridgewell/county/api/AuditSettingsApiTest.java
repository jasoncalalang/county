package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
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
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.semaphore.FakeSemaphore;

/** What the owner's settings saves record (plan PI6, B1 and B2). */
@QuarkusTest
class AuditSettingsApiTest {
  private static final Instant AT = manila("2026-12-23T14:00:00");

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

  private long owner(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.owner(c, tenant);
    }
  }

  private static Response settings(String body) {
    return given().basePath("").contentType("application/json").body(body).put("/api/settings");
  }

  private static Response window(String body) {
    return given()
        .basePath("")
        .contentType("application/json")
        .body(body)
        .put("/api/settings/order-window");
  }

  @Test
  @TestSecurity(
      user = "audit-settings",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-settings")})
  void aSettingsSaveRecordsTheFieldsThatDifferAndAnUnchangedOrRefusedSaveNothing()
      throws SQLException {
    long tenant = business("audit-settings");
    clock.pin(AT);
    String same = "{\"name\":\"Fixture business\",\"cutoff\":\"16:00\",\"deliveryDays\":[7,6,5,4,3,2,1]}";
    settings(same).then().statusCode(200);
    settings("{\"name\":\" \",\"cutoff\":\"15:00\",\"deliveryDays\":[1]}").then().statusCode(422);
    settings("{\"name\":\"Ridgewell\",\"cutoff\":\"25:00\",\"deliveryDays\":[1]}")
        .then()
        .statusCode(422);
    assertEquals(List.of(), entries(tenant));

    settings("{\"name\":\"Ridgewell\",\"cutoff\":\"15:30\",\"deliveryDays\":[1,3,5]}")
        .then()
        .statusCode(200);
    settings("{\"name\":\"Ridgewell\",\"cutoff\":\"15:30\",\"deliveryDays\":[5,3,1]}")
        .then()
        .statusCode(200);
    settings("{\"name\":\"Ridgewell\",\"cutoff\":\"14:00\",\"deliveryDays\":[1,3,5]}")
        .then()
        .statusCode(200);
    var entries = entries(tenant);
    assertEquals(2, entries.size());
    for (var entry : entries) {
      assertEquals("settings_changed", entry.get("action"));
      assertEquals(owner(tenant), AuditRows.id(entry, "actor_user_id"));
      assertEquals(AT, AuditCatalogApiTest.at(entry));
    }
    assertEquals(
        List.of(
            "name Fixture business -> Ridgewell",
            "cutoff 16:00 -> 15:30",
            "delivery_days 1,2,3,4,5,6,7 -> 1,3,5"),
        changes(entries.get(0)));
    assertEquals(List.of("cutoff 15:30 -> 14:00"), changes(entries.get(1)));
  }

  // The settings input takes a cut-off with seconds and the API answers it with them, so a move of
  // seconds alone is a change of the stored value and writes an entry.
  @Test
  @TestSecurity(
      user = "audit-settings-seconds",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-settings-seconds")})
  void aCutoffMovedBySecondsAloneIsRecordedToTheSecond() throws SQLException {
    long tenant = business("audit-settings-seconds");
    clock.pin(AT);
    String days = ",\"deliveryDays\":[1,2,3,4,5,6,7]}";
    settings("{\"name\":\"Fixture business\",\"cutoff\":\"16:00:59\"" + days)
        .then()
        .statusCode(200)
        .body("cutoff", equalTo("16:00:59"));
    settings("{\"name\":\"Fixture business\",\"cutoff\":\"16:00:59\"" + days).then().statusCode(200);
    settings("{\"name\":\"Fixture business\",\"cutoff\":\"16:05:10\"" + days).then().statusCode(200);
    var entries = entries(tenant);
    assertEquals(2, entries.size());
    assertEquals(List.of("cutoff 16:00 -> 16:00:59"), changes(entries.get(0)));
    assertEquals(List.of("cutoff 16:00:59 -> 16:05:10"), changes(entries.get(1)));
  }

  @Test
  @TestSecurity(
      user = "audit-order-window",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-order-window")})
  void anOrderWindowSaveRecordsTheFieldsThatDifferAndAnUnchangedOrRefusedSaveNothing()
      throws SQLException {
    long tenant = business("audit-order-window");
    clock.pin(AT);
    window("{\"restrictedDays\":[]}").then().statusCode(200);
    window("{\"start\":\"8am\",\"end\":\"12:00\",\"restrictedDays\":[]}").then().statusCode(422);
    window("{\"start\":\"12:00\",\"end\":\"08:00\",\"restrictedDays\":[]}").then().statusCode(422);
    window("{\"start\":\"08:00\",\"restrictedDays\":[]}").then().statusCode(422);
    assertEquals(List.of(), entries(tenant));

    window("{\"start\":\"08:00\",\"end\":\"12:30\",\"restrictedDays\":[7,6]}").then().statusCode(200);
    window("{\"start\":\"08:00\",\"end\":\"12:30\",\"restrictedDays\":[6,7]}").then().statusCode(200);
    window("{\"restrictedDays\":[]}").then().statusCode(200);
    var entries = entries(tenant);
    assertEquals(2, entries.size());
    for (var entry : entries) {
      assertEquals("order_window_changed", entry.get("action"));
      assertEquals(owner(tenant), AuditRows.id(entry, "actor_user_id"));
      assertEquals(AT, AuditCatalogApiTest.at(entry));
    }
    assertEquals(
        List.of(
            "order_window_start null -> 08:00",
            "order_window_end null -> 12:30",
            "restricted_days null -> 6,7"),
        changes(entries.get(0)));
    assertEquals(
        List.of(
            "order_window_start 08:00 -> null",
            "order_window_end 12:30 -> null",
            "restricted_days 6,7 -> null"),
        changes(entries.get(1)));
  }

  // Plan PI17, A-C3: the mode is all an entry says of an account.
  @Test
  @TestSecurity(
      user = "audit-online",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-online")})
  void connectingAPayMongoAccountRecordsItsModeAndNothingElse() throws SQLException {
    long tenant = business("audit-online");
    clock.pin(AT);
    OnlineApi.connect(OnlineApi.testKey('a')).then().statusCode(200);
    var entries = entries(tenant);
    assertEquals(1, entries.size());
    var entry = entries.getFirst();
    assertEquals("online_payments_connected", entry.get("action"));
    assertEquals(owner(tenant), AuditRows.id(entry, "actor_user_id"));
    assertEquals(AT, AuditCatalogApiTest.at(entry));
    assertEquals(List.of("online_payments_mode null -> test"), changes(entry));
  }

  // Plan PI17, A-C3
  @Test
  @TestSecurity(
      user = "audit-online-replaced",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-online-replaced")})
  void replacingAPayMongoAccountRecordsTheModeBeforeAndAfter() throws SQLException {
    long tenant = business("audit-online-replaced");
    clock.pin(AT);
    OnlineApi.connect(OnlineApi.testKey('a')).then().statusCode(200);
    OnlineApi.connect(OnlineApi.liveKey('b')).then().statusCode(200);
    var entries = entries(tenant);
    assertEquals(2, entries.size());
    assertEquals("online_payments_connected", entries.getLast().get("action"));
    assertEquals(
        List.of("online_payments_mode test -> live"), changes(entries.getLast()));
  }

  // Plan PI17, A-C3
  @Test
  @TestSecurity(
      user = "audit-online-gone",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-online-gone")})
  void disconnectingAPayMongoAccountIsRecordedOnceAndOnlyWhenThereIsOne() throws SQLException {
    long tenant = business("audit-online-gone");
    clock.pin(AT);
    OnlineApi.disconnect().then().statusCode(200);
    assertEquals(List.of(), entries(tenant));
    OnlineApi.connect(OnlineApi.liveKey('a')).then().statusCode(200);
    OnlineApi.disconnect().then().statusCode(200);
    OnlineApi.disconnect().then().statusCode(200);
    var entries = entries(tenant);
    assertEquals(2, entries.size());
    var entry = entries.getLast();
    assertEquals("online_payments_disconnected", entry.get("action"));
    assertEquals(owner(tenant), AuditRows.id(entry, "actor_user_id"));
    assertEquals(AT, AuditCatalogApiTest.at(entry));
    assertEquals(List.of("online_payments_mode live -> null"), changes(entry));
  }

  // Plan PI19, C-C1, T13: a sender name is all an entry says of an account.
  @Test
  @TestSecurity(
      user = "audit-sms",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-sms")})
  void connectingASemaphoreAccountRecordsItsSenderNameAndNothingElse() throws SQLException {
    long tenant = business("audit-sms");
    clock.pin(AT);
    for (String name : List.of("ROSA", "ROSA", "NENA"))
      SmsApi.connect(FakeSemaphore.key('a'), name).then().statusCode(200);
    var entries = entries(tenant);
    assertEquals(3, entries.size());
    for (var entry : entries) {
      assertEquals("sms_connected", entry.get("action"));
      assertEquals(owner(tenant), AuditRows.id(entry, "actor_user_id"));
      assertEquals(AT, AuditCatalogApiTest.at(entry));
    }
    assertEquals(List.of("sms_sender_name null -> ROSA"), changes(entries.get(0)));
    assertEquals(List.of(), changes(entries.get(1)));
    assertEquals(List.of("sms_sender_name ROSA -> NENA"), changes(entries.get(2)));
  }

  // Plan PI19, C-C1
  @Test
  @TestSecurity(
      user = "audit-sms-gone",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "audit-sms-gone")})
  void disconnectingASemaphoreAccountIsRecordedOnceAndOnlyWhenThereIsOne() throws SQLException {
    long tenant = business("audit-sms-gone");
    clock.pin(AT);
    SmsApi.disconnect().then().statusCode(200);
    assertEquals(List.of(), entries(tenant));
    SmsApi.connect(FakeSemaphore.key('a'), "ROSA").then().statusCode(200);
    SmsApi.disconnect().then().statusCode(200);
    SmsApi.disconnect().then().statusCode(200);
    var entries = entries(tenant);
    assertEquals(2, entries.size());
    var entry = entries.getLast();
    assertEquals("sms_disconnected", entry.get("action"));
    assertEquals(owner(tenant), AuditRows.id(entry, "actor_user_id"));
    assertEquals(AT, AuditCatalogApiTest.at(entry));
    assertEquals(List.of("sms_sender_name ROSA -> null"), changes(entry));
  }
}
