package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.TestClock;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.paymongo.FakePayMongo;
import ph.com.ridgewell.county.persistence.SecretBox;

/** An owner's PayMongo account (plan PI17, A-C1 and A-C3). */
@QuarkusTest
class OnlineConnectionApiTest {
  private static final Instant AT = TestClock.manila("2027-01-05T10:00:00");
  private static final Instant LATER = TestClock.manila("2027-01-06T11:00:00");

  FakePayMongo payMongo;
  @Inject AgroalDataSource source;
  @Inject SecretBox box;
  @Inject TestClock clock;

  @ConfigProperty(name = "county.public-url")
  String publicUrl;

  @BeforeEach
  void onAFixedDay() {
    clock.pin(AT);
    payMongo.reset();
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
      return OnlineFixtures.connections(c, tenant);
    }
  }

  private List<String> tablesHolding(String text) throws SQLException {
    try (Connection c = source.getConnection()) {
      return OnlineFixtures.tablesHolding(c, text);
    }
  }

  private static void says(Response answer, String state, Instant since) {
    answer
        .then()
        .statusCode(200)
        .body("$", aMapWithSize(3))
        .body("available", is(true))
        .body("state", is(state))
        .body("connectedAt", since == null ? nullValue() : is(since.toString()));
  }

  // A-C1
  @Test
  @TestSecurity(
      user = "online-connect",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-connect")})
  void theOwnerConnectsATestAccountAndCountyRegistersItsOwnEndpointWithTheKey() throws SQLException {
    long tenant = business("online-connect");
    says(OnlineApi.status(), "none", null);

    String key = OnlineApi.testKey('c');
    says(OnlineApi.connect(key), "test", AT);
    says(OnlineApi.status(), "test", AT);

    assertEquals(1, payMongo.calls().size(), payMongo.calls().toString());
    var call = payMongo.calls().getFirst();
    assertEquals("POST /v1/webhooks", call.method() + " " + call.path());
    assertEquals(key, call.key());
    var sent = new JsonPath(call.body());
    assertEquals(
        List.of("checkout_session.payment.paid"), sent.getList("data.attributes.events"));
    String address = sent.getString("data.attributes.url");
    assertTrue(
        address.matches(
            Pattern.quote(publicUrl) + "/api/webhooks/paymongo/[A-Za-z0-9_-]{22}"),
        address);

    var stored = connections(tenant);
    assertEquals(1, stored.size());
    var connection = stored.getFirst();
    String hook = (String) connection.get("hook");
    assertTrue(address.endsWith("/" + hook), address + " is not of " + hook);
    assertEquals(false, connection.get("live"));
    assertTrue(((String) connection.get("provider_webhook_id")).startsWith("hook_"));
    assertEquals(
        Optional.of(new Secret(key)),
        box.open(
            (String) connection.get("key_sealed"),
            new SecretBox.Place(tenant, hook, SecretBox.Purpose.KEY)));
    assertEquals(
        Optional.of(new Secret(payMongo.signingSecret())),
        box.open(
            (String) connection.get("webhook_sealed"),
            new SecretBox.Place(tenant, hook, SecretBox.Purpose.WEBHOOK)));
    assertEquals(List.of(), tablesHolding(key));
    assertEquals(List.of(), tablesHolding(payMongo.signingSecret()));
    assertEquals(List.of("payment_connection"), tablesHolding(hook), "the search finds what is there");
  }

  // A-C1
  @Test
  @TestSecurity(
      user = "online-connect-live",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-connect-live")})
  void aLiveKeyReadsLive() throws SQLException {
    long tenant = business("online-connect-live");
    says(OnlineApi.connect(OnlineApi.liveKey('c')), "live", AT);
    says(OnlineApi.status(), "live", AT);
    assertEquals(true, connections(tenant).getFirst().get("live"));
  }

  // T10: what is stored no longer opens, as after the deployment's key was lost.
  @Test
  @TestSecurity(
      user = "online-unreadable",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-unreadable")})
  void aConnectionWithAValueThatDoesNotOpenReadsUnreadable() throws SQLException {
    long tenant = business("online-unreadable");
    OnlineApi.connect(OnlineApi.testKey('u')).then().statusCode(200);
    for (String swapped : List.of("key_sealed = webhook_sealed", "webhook_sealed = key_sealed"))
      try (Connection c = source.getConnection()) {
        c.setAutoCommit(false);
        var before = connections(tenant).getFirst();
        TestSql.execute(c, "UPDATE payment_connection SET " + swapped + " WHERE tenant_id = ?", tenant);
        c.commit();
        says(OnlineApi.status(), "unreadable", AT);
        TestSql.execute(
            c,
            "UPDATE payment_connection SET key_sealed = ?, webhook_sealed = ? WHERE tenant_id = ?",
            before.get("key_sealed"),
            before.get("webhook_sealed"),
            tenant);
        c.commit();
      }
    says(OnlineApi.status(), "test", AT);
  }

  // A-C3
  @Test
  @TestSecurity(
      user = "online-same-key",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-same-key")})
  void theSameKeyAgainCallsNobodyAndChangesNothing() throws SQLException {
    long tenant = business("online-same-key");
    String key = OnlineApi.testKey('s');
    says(OnlineApi.connect(key), "test", AT);
    var before = connections(tenant);
    clock.pin(LATER);
    says(OnlineApi.connect(key), "test", AT);
    assertEquals(1, payMongo.calls().size());
    assertEquals(before, connections(tenant));
    try (Connection c = source.getConnection()) {
      assertEquals(List.of("online_payments_connected"), AuditRows.actions(c, tenant));
    }
  }

  // T10: the owner of an unreadable connection connects again, and may well send the key they have.
  @Test
  @TestSecurity(
      user = "online-same-key-mends",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-same-key-mends")})
  void theSameKeyAgainConnectsAnewWhenTheSigningSecretNoLongerOpens() throws SQLException {
    long tenant = business("online-same-key-mends");
    String key = OnlineApi.testKey('m');
    says(OnlineApi.connect(key), "test", AT);
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c, "UPDATE payment_connection SET webhook_sealed = key_sealed WHERE tenant_id = ?", tenant);
    }
    clock.pin(LATER);
    says(OnlineApi.connect(key), "test", LATER);
    assertEquals(2, payMongo.calls().size());
    assertEquals(2, connections(tenant).size());
  }

  // A-C3, T24
  @Test
  @TestSecurity(
      user = "online-another-key",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-another-key")})
  void anotherKeyTakesThePlaceOfTheFirstWhoseKeyIsErased() throws SQLException {
    long tenant = business("online-another-key");
    OnlineApi.connect(OnlineApi.testKey('a')).then().statusCode(200);
    var first = connections(tenant).getFirst();
    clock.pin(LATER);
    String key = OnlineApi.liveKey('b');
    says(OnlineApi.connect(key), "live", LATER);
    says(OnlineApi.status(), "live", LATER);

    assertEquals(key, payMongo.calls().getLast().key());
    var stored = connections(tenant);
    assertEquals(2, stored.size());
    var ended = stored.getFirst();
    assertEquals(first.get("id"), ended.get("id"));
    assertEquals(LATER, AuditRows.instant(ended.get("ended_at")));
    assertNull(ended.get("key_sealed"));
    assertEquals(first.get("webhook_sealed"), ended.get("webhook_sealed"));
    assertEquals(first.get("hook"), ended.get("hook"));
    var current = stored.getLast();
    assertNull(current.get("ended_at"));
    assertNotEquals(first.get("hook"), current.get("hook"));
    assertTrue(
        payMongo.calls().getLast().body().contains((String) current.get("hook")),
        "the second endpoint has the second hook");
  }

  // A-C3, T24
  @Test
  @TestSecurity(
      user = "online-disconnect",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-disconnect")})
  void disconnectingErasesTheKeyAndKeepsWhatTheEndpointSignsWith() throws SQLException {
    long tenant = business("online-disconnect");
    says(OnlineApi.disconnect(), "none", null);
    assertEquals(List.of(), connections(tenant));

    String key = OnlineApi.testKey('d');
    OnlineApi.connect(key).then().statusCode(200);
    var before = connections(tenant).getFirst();
    clock.pin(LATER);
    for (int time = 1; time <= 2; time++) {
      says(OnlineApi.disconnect(), "none", null);
      says(OnlineApi.status(), "none", null);
      var stored = connections(tenant);
      assertEquals(1, stored.size());
      assertEquals(LATER, AuditRows.instant(stored.getFirst().get("ended_at")));
      assertNull(stored.getFirst().get("key_sealed"));
      assertEquals(before.get("webhook_sealed"), stored.getFirst().get("webhook_sealed"));
      clock.pin(LATER.plusSeconds(60));
    }
    assertEquals(1, payMongo.calls().size(), "disconnecting calls nobody");

    says(OnlineApi.connect(key), "test", LATER.plusSeconds(60));
    assertEquals(2, connections(tenant).size());
  }
}
