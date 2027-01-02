package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static ph.com.ridgewell.county.semaphore.FakeSemaphore.key;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.Paging;
import ph.com.ridgewell.county.semaphore.FakeSemaphore;

/** What is no key or no sender name is refused, and nothing is stored (plan PI19, C-V1, T15). */
@QuarkusTest
class SmsInputApiTest {
  private static final String KEY_FORM =
      "Enter the API key as Semaphore shows it: letters and digits";
  private static final String NAME_FORM =
      "Enter a sender name registered with Semaphore: up to 11 letters and digits";

  FakeSemaphore semaphore;
  @Inject AgroalDataSource source;

  @BeforeEach
  void forgetCalls() {
    semaphore.reset();
  }

  private long business(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestOwners.createBusiness(c, subject);
    }
  }

  private void nothingStored(long tenant) throws SQLException {
    assertEquals(List.of(), semaphore.calls());
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), SmsFixtures.connections(c, tenant));
      assertEquals(List.of(), AuditRows.entries(c, tenant));
    }
  }

  /** What is sent for a field as JSON, and what says so beside it. */
  private record Bad(String json, String message) {}

  private static void refused(String field, Bad bad, String body) {
    var answer = SmsApi.send(body);
    answer
        .then()
        .statusCode(422)
        .contentType("application/problem+json")
        .body("detail", is("Check the submitted fields"))
        .body("errors", is(Map.of(field, bad.message())));
    String typed = bad.json().replaceAll("[\"\\[\\]]", "");
    if (typed.strip().length() > 4)
      assertFalse(answer.asString().contains(typed), "it repeats what was sent");
  }

  @Test
  @TestSecurity(
      user = "sms-input-key",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-input-key")})
  void whatIsNoKeyIsRefusedOnTheFieldWithoutACallAndIsNotRepeated() throws SQLException {
    long tenant = business("sms-input-key");
    for (Bad bad :
        List.of(
            new Bad("null", "Enter the API key"),
            new Bad("1234567890123", "Enter text"),
            new Bad("[\"" + key('l') + "\"]", "Enter text"),
            new Bad("\"\"", KEY_FORM),
            new Bad("\"   \"", KEY_FORM),
            new Bad("\"" + "k".repeat(101) + "\"", KEY_FORM),
            new Bad("\"" + "k".repeat(7) + "\"", KEY_FORM),
            new Bad("\"" + "k".repeat(16) + " " + "k".repeat(15) + "\"", KEY_FORM),
            new Bad("\" " + key('k') + "\"", KEY_FORM),
            new Bad("\"" + "k".repeat(20) + "&sendername=X\"", KEY_FORM),
            new Bad("\"" + "k".repeat(20) + "\\n\"", KEY_FORM)))
      refused("apiKey", bad, "{\"apiKey\":" + bad.json() + "}");
    nothingStored(tenant);

    SmsApi.connect("k".repeat(100)).then().statusCode(200);
  }

  @Test
  @TestSecurity(
      user = "sms-input-name",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-input-name")})
  void whatIsNoSenderNameIsRefusedOnTheFieldWithoutACallAndIsNotRepeated() throws SQLException {
    long tenant = business("sms-input-name");
    for (Bad bad :
        List.of(
            new Bad("\"ROSASTOCINO12\"", NAME_FORM),
            new Bad("\"ROSASTOCINO1\"", NAME_FORM),
            new Bad("\"rosa.ph\"", NAME_FORM),
            new Bad("\"ROSA CO\"", NAME_FORM),
            new Bad("\"\"", NAME_FORM),
            new Bad("\"   \"", NAME_FORM),
            new Bad("\"ROSA\\n\"", NAME_FORM)))
      refused(
          "senderName", bad, "{\"apiKey\":\"" + key('n') + "\",\"senderName\":" + bad.json() + "}");
    nothingStored(tenant);

    SmsApi.connect(key('n'), "ROSASTOCINO").then().statusCode(200);
  }

  @Test
  @TestSecurity(
      user = "sms-input-none",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-input-none")})
  void aMissingBodyAndAMissingKeyAreRefused() throws SQLException {
    long tenant = business("sms-input-none");
    SmsApi.send("").then().statusCode(422).body("errors", hasKey("body"));
    SmsApi.send("{\"senderName\":\"ROSA\"}")
        .then()
        .statusCode(422)
        .body("errors", is(Map.of("apiKey", "Enter the API key")));
    nothingStored(tenant);
  }

  // C-L1
  @Test
  @TestSecurity(
      user = "sms-input-list",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-input-list")})
  void aPageOfTextsHasTheLimitAndTheCursorOfEveryList() throws SQLException {
    try (Connection c = source.getConnection()) {
      TestOwners.createBusiness(c, "sms-input-list");
    }
    for (String limit : List.of("0", "201", "-1", "ten", ""))
      SmsApi.list("?limit=" + limit)
          .then()
          .statusCode(422)
          .body("errors.limit", is("Use a number from 1 to 200"))
          .body("errors.size()", is(1));
    for (String after :
        List.of("", "x", Cursors.NOTIFICATIONS.encode(new Paging.NotificationKey(5))))
      SmsApi.list("?after=" + after)
          .then()
          .statusCode(422)
          .body("errors.after", is("Use the nextCursor of the previous page"))
          .body("errors.size()", is(1));
    SmsApi.list("?limit=200").then().statusCode(200);
  }
}
