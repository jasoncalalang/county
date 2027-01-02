package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ph.com.ridgewell.county.semaphore.FakeSemaphore.ACCOUNT;
import static ph.com.ridgewell.county.semaphore.FakeSemaphore.key;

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
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.persistence.SecretBox;
import ph.com.ridgewell.county.semaphore.FakeSemaphore;

/** An owner's Semaphore account (plan PI19, C-C1 and C-S1). */
@QuarkusTest
class SmsConnectionApiTest {
  private static final Instant AT = TestClock.manila("2027-01-05T10:00:00");
  private static final Instant LATER = TestClock.manila("2027-01-06T11:00:00");

  FakeSemaphore semaphore;
  @Inject AgroalDataSource source;
  @Inject SecretBox box;
  @Inject TestClock clock;

  @BeforeEach
  void onAFixedDay() {
    clock.pin(AT);
    semaphore.reset();
  }

  @AfterEach
  void releaseClock() {
    clock.release();
  }

  private long business(String subject) throws SQLException {
    try (Connection c = source.getConnection()) {
      return TestOwners.createBusiness(c, subject);
    }
  }

  private List<Map<String, Object>> connections(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return SmsFixtures.connections(c, tenant);
    }
  }

  private List<String> tablesHolding(String text) throws SQLException {
    try (Connection c = source.getConnection()) {
      return OnlineFixtures.tablesHolding(c, text);
    }
  }

  private void nothingStored(long tenant) throws SQLException {
    assertEquals(List.of(), connections(tenant));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), AuditRows.entries(c, tenant));
    }
  }

  private static void connected(Response answer, String senderName, Instant since) {
    answer
        .then()
        .statusCode(200)
        .body("$", aMapWithSize(4))
        .body("available", is(true))
        .body("connected", is(true))
        .body("senderName", is(senderName))
        .body("connectedAt", is(since.toString()));
  }

  private static void notConnected(Response answer) {
    answer
        .then()
        .statusCode(200)
        .body("$", aMapWithSize(4))
        .body("available", is(true))
        .body("connected", is(false))
        .body("senderName", nullValue())
        .body("connectedAt", nullValue());
  }

  // C-C1, C-S1
  @Test
  @TestSecurity(
      user = "sms-connect",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-connect")})
  void theOwnerConnectsAnAccountThatSemaphoreKnowsAndItsKeyIsStoredSealed() throws SQLException {
    long tenant = business("sms-connect");
    notConnected(SmsApi.status());
    assertEquals(List.of(), semaphore.calls());

    String key = key('c');
    connected(SmsApi.connect(key, "ROSA"), "ROSA", AT);
    connected(SmsApi.status(), "ROSA", AT);

    assertEquals(1, semaphore.calls().size(), semaphore.calls().toString());
    assertEquals(ACCOUNT, semaphore.calls().getFirst().operation());
    assertEquals(Map.of("apikey", key), semaphore.calls().getFirst().asked());

    var connection = connections(tenant).getFirst();
    assertEquals(1, connections(tenant).size());
    String ref = (String) connection.get("ref");
    assertTrue(ref.matches("[A-Za-z0-9_-]{22}"), ref);
    String sealed = (String) connection.get("key_sealed");
    var purpose = SecretBox.Purpose.SMS;
    assertEquals(
        Optional.of(new Secret(key)), box.open(sealed, new SecretBox.Place(tenant, ref, purpose)));
    for (var elsewhere :
        List.of(
            new SecretBox.Place(tenant + 1, ref, purpose),
            new SecretBox.Place(tenant, "r".repeat(22), purpose),
            new SecretBox.Place(tenant, ref, SecretBox.Purpose.KEY)))
      assertEquals(Optional.empty(), box.open(sealed, elsewhere));
    assertEquals(List.of(), tablesHolding(key));
    assertEquals(List.of("sms_connection"), tablesHolding(ref), "the search finds what is there");
  }

  // ADR 0028, 16: an account has a sender name by itself.
  @Test
  @TestSecurity(
      user = "sms-connect-plain",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-connect-plain")})
  void aSenderNameNeedNotBeGiven() throws SQLException {
    long tenant = business("sms-connect-plain");
    connected(SmsApi.connect(key('p')), null, AT);
    connected(SmsApi.send("{\"apiKey\":\"" + key('p') + "\",\"senderName\":null}"), null, AT);
    assertNull(connections(tenant).getLast().get("sender_name"));
  }

  // C-C1
  @Test
  @TestSecurity(
      user = "sms-replace",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-replace")})
  void anotherAccountTakesThePlaceOfTheFirstWhoseKeyIsErased() throws SQLException {
    long tenant = business("sms-replace");
    SmsApi.connect(key('a'), "ROSA").then().statusCode(200);
    var first = connections(tenant).getFirst();
    clock.pin(LATER);
    connected(SmsApi.connect(key('b')), null, LATER);
    connected(SmsApi.status(), null, LATER);

    assertEquals(key('b'), semaphore.calls().getLast().asked().get("apikey"));
    var stored = connections(tenant);
    assertEquals(2, stored.size());
    var ended = stored.getFirst();
    assertEquals(first.get("id"), ended.get("id"));
    assertEquals(LATER, AuditRows.instant(ended.get("ended_at")));
    assertNull(ended.get("key_sealed"));
    assertNull(stored.getLast().get("ended_at"));
    assertNotEquals(first.get("ref"), stored.getLast().get("ref"));
  }

  // C-C1, T15
  @Test
  @TestSecurity(
      user = "sms-key-refused",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-key-refused")})
  void aKeyThatSemaphoreDoesNotKnowIsRefusedOnTheFieldAndNothingIsStored() throws SQLException {
    long tenant = business("sms-key-refused");
    semaphore.answers(ACCOUNT, 200, "{\"error\":\"not known here\"}");
    String key = key('r');
    var answer = SmsApi.connect(key, "ROSA");
    answer
        .then()
        .statusCode(422)
        .contentType("application/problem+json")
        .body("errors", is(Map.of("apiKey", "Semaphore did not accept this key")));
    assertFalse(answer.asString().contains(key), "it repeats the key");
    assertFalse(answer.asString().contains("not known here"), "it repeats Semaphore's answer");
    nothingStored(tenant);
  }

  // C-C1
  @Test
  @TestSecurity(
      user = "sms-semaphore-down",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-semaphore-down")})
  void whenSemaphoreDoesNotAnswerNothingIsChanged() throws SQLException {
    long tenant = business("sms-semaphore-down");
    semaphore.hangsUp(ACCOUNT);
    var answer = SmsApi.connect(key('d'));
    answer
        .then()
        .statusCode(503)
        .contentType("application/problem+json")
        .body(
            "detail",
            is("Semaphore could not confirm this key. Nothing was changed. Try again."));
    assertFalse(answer.asString().contains(key('d')), "it repeats the key");
    nothingStored(tenant);

    semaphore.reset();
    SmsApi.connect(key('d')).then().statusCode(200);
    var before = connections(tenant);
    semaphore.answers(ACCOUNT, 500, "");
    SmsApi.connect(key('e')).then().statusCode(503);
    assertEquals(before, connections(tenant));
    connected(SmsApi.status(), null, AT);
  }

  // The deployment's sealing key was lost: nobody can be texted with what is stored.
  @Test
  @TestSecurity(
      user = "sms-unreadable",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-unreadable")})
  void anAccountWhoseKeyDoesNotOpenReadsNotConnectedAndIsReplaced() throws SQLException {
    long tenant = business("sms-unreadable");
    SmsApi.connect(key('u'), "ROSA").then().statusCode(200);
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c, "UPDATE sms_connection SET key_sealed = 'v1.none.none' WHERE tenant_id = ?", tenant);
    }
    notConnected(SmsApi.status());
    clock.pin(LATER);
    connected(SmsApi.connect(key('u'), "ROSA"), "ROSA", LATER);
  }

  // C-C1
  @Test
  @TestSecurity(
      user = "sms-disconnect",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-disconnect")})
  void disconnectingErasesTheKeyAndAsksSemaphoreNothing() throws SQLException {
    long tenant = business("sms-disconnect");
    notConnected(SmsApi.disconnect());
    assertEquals(List.of(), connections(tenant));

    SmsApi.connect(key('d'), "ROSA").then().statusCode(200);
    clock.pin(LATER);
    for (int time = 1; time <= 2; time++) {
      notConnected(SmsApi.disconnect());
      notConnected(SmsApi.status());
      var stored = connections(tenant);
      assertEquals(1, stored.size());
      assertEquals(LATER, AuditRows.instant(stored.getFirst().get("ended_at")));
      assertNull(stored.getFirst().get("key_sealed"));
      clock.pin(LATER.plusSeconds(60));
    }
    assertEquals(1, semaphore.calls().size());

    connected(SmsApi.connect(key('d')), null, LATER.plusSeconds(60));
    assertEquals(2, connections(tenant).size());
  }
}
