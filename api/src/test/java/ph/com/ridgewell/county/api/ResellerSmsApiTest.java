package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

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
import ph.com.ridgewell.county.persistence.ResellerTexts;

/** Whether a reseller is texted (plan PI19, C-W1; ADR 0028, 17). */
@QuarkusTest
class ResellerSmsApiTest {
  private static final Instant AT = TestClock.manila(PaymentShop.TODAY + "T10:00:00");

  @Inject AgroalDataSource source;
  @Inject TestClock clock;
  @Inject ResellerTexts texts;

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private PaymentShop shop(String owner) throws SQLException {
    try (Connection c = source.getConnection()) {
      return PaymentShop.make(c, owner);
    }
  }

  private List<Map<String, Object>> entries(PaymentShop s) throws SQLException {
    try (Connection c = source.getConnection()) {
      return AuditRows.entries(c, s.tenant());
    }
  }

  private static boolean listed(long reseller) {
    return given()
        .basePath("")
        .get("/api/resellers")
        .then()
        .statusCode(200)
        .extract()
        .jsonPath()
        .getBoolean("items.find { it.id == " + reseller + " }.sms");
  }

  @Test
  @TestSecurity(
      user = "reseller-sms",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "reseller-sms")})
  void aResellerIsOffUntilTheOwnerStartsThemAndAgainWhenStopped() throws SQLException {
    var s = shop("reseller-sms");
    long rosa = s.rosa().id();
    clock.pin(AT);
    assertFalse(listed(rosa));
    SmsApi.start(rosa).then().statusCode(200).body("id", is((int) rosa)).body("sms", is(true));
    assertEquals(true, listed(rosa));
    assertFalse(listed(s.ben().id()), "one reseller's switch is not another's");

    // Whatever else is changed of the reseller leaves it as it is.
    given()
        .basePath("")
        .contentType("application/json")
        .body("{\"name\":\"Rosa B\",\"mobile\":\"+639171234567\"}")
        .put("/api/resellers/" + rosa)
        .then()
        .statusCode(200)
        .body("sms", is(true));

    SmsApi.stop(rosa).then().statusCode(200).body("sms", is(false));
    assertFalse(listed(rosa));
  }

  @Test
  @TestSecurity(
      user = "reseller-sms-again",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "reseller-sms-again")})
  void eachChangeIsRecordedOnceAndOneAlreadySoIsNot() throws SQLException {
    var s = shop("reseller-sms-again");
    long rosa = s.rosa().id();
    clock.pin(AT);
    SmsApi.stop(rosa).then().statusCode(200).body("sms", is(false));
    assertEquals(List.of(), entries(s));
    for (int time = 1; time <= 2; time++) SmsApi.start(rosa).then().statusCode(200);
    for (int time = 1; time <= 2; time++) SmsApi.stop(rosa).then().statusCode(200);
    var entries = entries(s);
    assertEquals(
        List.of("reseller_sms_started", "reseller_sms_stopped"),
        entries.stream().map(e -> e.get("action")).toList());
    for (var entry : entries) {
      assertEquals(rosa, AuditRows.id(entry, "reseller_id"));
      assertEquals(AT, AuditCatalogApiTest.at(entry));
      try (Connection c = source.getConnection()) {
        assertEquals(s.owner(c), AuditRows.id(entry, "actor_user_id"));
        assertEquals(List.of(), AuditRows.changes(c, AuditRows.id(entry, "id")));
      }
    }
  }

  // ADR 0028, 17: who hears from a reseller that they want no texts can stop them at once.
  @Test
  @TestSecurity(
      user = "reseller-sms-staff",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "reseller-sms-staff")})
  void aStaffMemberStopsAResellerAndCannotStartOne() throws SQLException {
    var s = shop("reseller-sms-staff-owner");
    long rosa = s.rosa().id();
    try (Connection c = source.getConnection()) {
      TestOwners.addStaff(c, s.tenant(), "reseller-sms-staff");
    }
    texts.start("reseller-sms-staff-owner", rosa);
    SmsApi.start(s.ben().id()).then().statusCode(403);
    SmsApi.stop(rosa).then().statusCode(200).body("sms", is(false));
    SmsApi.start(rosa).then().statusCode(403);
    assertFalse(listed(rosa));
    assertFalse(listed(s.ben().id()));
  }

  @Test
  @TestSecurity(
      user = "reseller-sms-nobody",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "reseller-sms-nobody")})
  void aResellerThatIsNotThereIsNotFound() throws SQLException {
    shop("reseller-sms-nobody");
    for (var answer : List.of(SmsApi.start(Long.MAX_VALUE), SmsApi.stop(Long.MAX_VALUE)))
      answer.then().statusCode(404).body("detail", is("Not found"));
  }
}
