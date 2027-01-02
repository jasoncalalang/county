package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;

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

/** A deployment that was given no sealing key (plan PI17, A-U1, T12). */
@QuarkusTest
@TestProfile(OnlineUnavailableApiTest.NoSealingKey.class)
class OnlineUnavailableApiTest {
  /**
   * The variable set to nothing, which is how a deployment without it reads. SmsUnavailableApiTest
   * runs in it too: each profile is one more application in memory.
   */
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

  FakePayMongo payMongo;
  @Inject AgroalDataSource source;

  @Test
  @TestSecurity(
      user = "online-unavailable",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-unavailable")})
  void nothingCanBeConnectedAndTheRestWorks() throws SQLException {
    payMongo.reset();
    long tenant;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "online-unavailable");
    }
    for (int time = 1; time <= 2; time++) {
      OnlineApi.status()
          .then()
          .statusCode(200)
          .body("available", is(false))
          .body("state", is("none"))
          .body("connectedAt", nullValue());
      OnlineApi.connect(OnlineApi.testKey('u'))
          .then()
          .statusCode(503)
          .contentType("application/problem+json")
          .body("detail", is("Online payments are not set up on this server"));
    }
    assertEquals(List.of(), payMongo.calls());
    try (Connection c = source.getConnection()) {
      assertEquals(List.of(), OnlineFixtures.connections(c, tenant));
    }
    OnlineApi.disconnect().then().statusCode(200).body("state", is("none"));
    given().basePath("").get("/api/orders").then().statusCode(200).body("items", hasSize(0));
  }

  // T12: the key was taken away after a business connected.
  @Test
  @TestSecurity(
      user = "online-key-gone",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-key-gone")})
  void aConnectionMadeBeforeIsUnreadableAndCanBeEnded() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = TestOwners.createBusiness(c, "online-key-gone");
      TestSql.execute(
          c, OnlineFixtures.CONNECTION, tenant, "keygone".repeat(3) + "a", "v1.none.none", null);
    }
    OnlineApi.status().then().statusCode(200).body("available", is(false)).body("state", is("unreadable"));
    OnlineApi.disconnect().then().statusCode(200).body("state", is("none"));
  }
}
