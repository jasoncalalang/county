package ph.com.ridgewell.county.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.OnlineRecords;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.paymongo.FakePayMongo;
import ph.com.ridgewell.county.persistence.OnlineConnections;

/** A business's PayMongo account and who is not of it (plan PI17, A-I1 and A-Z1). */
@QuarkusTest
class OnlineIsolationTest {
  FakePayMongo payMongo;
  @Inject AgroalDataSource source;
  @Inject OnlineConnections connections;

  // A-Z1, T3
  @Test
  void theConnectionRefusesNoCredentialAndALinkTokenAndIsNotUnderTheLink() throws SQLException {
    String token;
    try (Connection c = source.getConnection()) {
      token = PaymentShop.make(c, "online-link-" + UUID.randomUUID()).rosa().token();
    }
    var operations =
        AccessTable.LEVELS.keySet().stream().filter(o -> o.endsWith(OnlineApi.PATH)).toList();
    assertFalse(operations.isEmpty());
    for (String operation : operations) {
      String verb = operation.split(" ")[0];
      for (String bearer : List.of("", "Bearer " + token)) {
        var request =
            given()
                .basePath("")
                .contentType("application/json")
                .body(AccessTable.validBody(operation));
        if (!bearer.isEmpty()) request.header("Authorization", bearer);
        request.request(verb, "/api/" + OnlineApi.PATH).then().statusCode(401);
      }
      given()
          .basePath("")
          .contentType("application/json")
          .body(AccessTable.validBody(operation))
          .request(verb, "/api/order/" + token + "/" + OnlineApi.PATH)
          .then()
          .statusCode(404);
    }
  }

  // A-I1, T1
  @Test
  @TestSecurity(
      user = "online-tenant-b",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-tenant-b")})
  void anotherBusinessConnectsReplacesAndDisconnectsWithoutTouchingThisOne() throws SQLException {
    payMongo.reset();
    long a;
    try (Connection c = source.getConnection()) {
      a = TestOwners.createBusiness(c, "online-tenant-a");
      TestOwners.createBusiness(c, "online-tenant-b");
    }
    var ofA = connections.connect("online-tenant-a", new Secret(OnlineApi.liveKey('a')));
    assertEquals(OnlineRecords.ConnectionState.LIVE, ofA.state());
    var before = stored(a);

    List<Supplier<Response>> ofB =
        List.of(
            OnlineApi::disconnect,
            () -> OnlineApi.connect(OnlineApi.testKey('b')),
            // A's own key: one business says nothing of what another has.
            () -> OnlineApi.connect(OnlineApi.liveKey('a')),
            OnlineApi::disconnect);
    List<String> states = new ArrayList<>();
    states.add(OnlineApi.status().path("state"));
    for (var request : ofB) {
      request.get().then().statusCode(200);
      states.add(OnlineApi.status().path("state"));
      assertEquals(before, stored(a));
      assertEquals(ofA, connections.status("online-tenant-a"));
    }
    assertEquals(List.of("none", "none", "test", "live", "none"), states);
    assertEquals(3, payMongo.calls().size());
  }

  private List<Object> stored(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return List.of(OnlineFixtures.connections(c, tenant), AuditRows.entries(c, tenant));
    }
  }
}
