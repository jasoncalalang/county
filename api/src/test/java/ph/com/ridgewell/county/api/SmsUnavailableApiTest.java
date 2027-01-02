package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static ph.com.ridgewell.county.semaphore.FakeSemaphore.key;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.paymongo.FakePayMongo;
import ph.com.ridgewell.county.semaphore.FakeSemaphore;

/** A deployment that was given no sealing key (plan PI19, C-U1). */
@QuarkusTest
@TestProfile(SmsUnavailableApiTest.NoSealingKey.class)
class SmsUnavailableApiTest {
  public static class NoSealingKey implements QuarkusTestProfile {
    @Override
    public boolean disableGlobalTestResources() {
      return true;
    }

    @Override
    public List<TestResourceEntry> testResources() {
      return List.of(
          new TestResourceEntry(FakePayMongo.class, Map.of("county.secrets-key", "")),
          new TestResourceEntry(FakeSemaphore.class));
    }
  }

  FakeSemaphore semaphore;
  @Inject AgroalDataSource source;

  private static void notAvailable() {
    SmsApi.status()
        .then()
        .statusCode(200)
        .body("available", is(false))
        .body("connected", is(false))
        .body("senderName", nullValue())
        .body("connectedAt", nullValue());
  }

  @Test
  @TestSecurity(
      user = "sms-unavailable",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-unavailable")})
  void nothingCanBeConnectedAndNoKeyIsSentToSemaphore() throws SQLException {
    semaphore.reset();
    long tenant;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "sms-unavailable");
    }
    notAvailable();
    SmsApi.connect(key('u'))
        .then()
        .statusCode(503)
        .contentType("application/problem+json")
        .body("detail", is("Text messages are not set up on this server"));
    notAvailable();
    assertEquals(List.of(), semaphore.calls());
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), SmsFixtures.connections(c, tenant));
    }
    SmsApi.disconnect().then().statusCode(200).body("connected", is(false));
    given().basePath("").get("/api/orders").then().statusCode(200).body("items", hasSize(0));
  }

  // The key was taken away after a business connected.
  @Test
  @TestSecurity(
      user = "sms-key-gone",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-key-gone")})
  void anAccountConnectedBeforeReadsNotConnectedAndCanBeEnded() throws SQLException {
    long tenant;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "sms-key-gone");
      TestSql.execute(c, SmsFixtures.CONNECTION, tenant, "smskeygone".repeat(2) + "ab", "v1.none.none", null);
    }
    notAvailable();
    SmsApi.disconnect().then().statusCode(200).body("connected", is(false));
    try (Connection c = source.getConnection()) {
      assertEquals(null, SmsFixtures.connections(c, tenant).getFirst().get("key_sealed"));
    }
  }
}
