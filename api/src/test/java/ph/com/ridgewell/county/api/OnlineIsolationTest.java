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
import io.restassured.response.Response;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.domain.OnlineRecords;
import ph.com.ridgewell.county.domain.Secret;
import ph.com.ridgewell.county.paymongo.FakePayMongo;
import ph.com.ridgewell.county.persistence.OnlineConnections;

/** A business's PayMongo account and who is not of it (plan PI17, A-I1, A-Z1 and B-I1). */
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

  // B-Z1, T3: a reseller has a check of their own, by the link, and not the business's.
  @Test
  void theCheckOfTheBusinessRefusesNoCredentialAndALinkToken() throws SQLException {
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, "online-check-link-" + UUID.randomUUID());
    }
    OnlineApi.checkAsMember(s.rosa().thousand()).then().statusCode(401);
    given()
        .basePath("")
        .header("Authorization", "Bearer " + s.rosa().token())
        .post("/api/orders/" + s.rosa().thousand() + "/online-payment/check")
        .then()
        .statusCode(401);
  }

  // B-I1, T1: the other business's order has a session that its own check would read.
  @Test
  @TestSecurity(
      user = "online-check-b",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-check-b")})
  void aMemberChecksNoOrderOfAnotherBusiness() throws SQLException {
    payMongo.reset();
    PaymentShop a;
    PaymentShop b;
    try (Connection c = source.getConnection()) {
      a = PaymentShop.make(c, "online-check-a");
      b = PaymentShop.make(c, "online-check-b");
    }
    connections.connect("online-check-a", new Secret(OnlineApi.testKey('a')));
    OnlineApi.connect(OnlineApi.testKey('b')).then().statusCode(200);
    OnlineApi.paidAt(a.rosa().token(), a.rosa().thousand());
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c,
          "UPDATE payment_session SET called_at = now() - interval '1 day' WHERE tenant_id = ?",
          a.tenant());
    }
    OnlineApi.checkAsMember(b.rosa().thousand()).then().statusCode(200);
    int calls = payMongo.calls().size();
    var before = List.of(stored(a.tenant()), stored(b.tenant()));

    for (long order : List.of(a.rosa().thousand(), Long.MAX_VALUE))
      OnlineApi.checkAsMember(order).then().statusCode(404).body("detail", is("Not found"));

    assertEquals(before, List.of(stored(a.tenant()), stored(b.tenant())));
    assertEquals(calls, payMongo.calls().size());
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

  // B-I1, T2
  @Test
  @TestSecurity(
      user = "online-links",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-links")})
  void aLinkReachesItsOwnResellersOrdersAndADeadLinkNone() throws SQLException {
    payMongo.reset();
    PaymentShop s;
    PaymentShop b;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, "online-links");
      b = PaymentShop.make(c, "online-links-b");
    }
    connections.connect("online-links-b", new Secret(OnlineApi.testKey('b')));
    OnlineApi.connect(OnlineApi.testKey('a')).then().statusCode(200);
    // Sessions that their own links would have read.
    OnlineApi.paidAt(s.ben().token(), s.ben().thousand());
    OnlineApi.paidAt(b.rosa().token(), b.rosa().thousand());
    try (Connection c = source.getConnection()) {
      TestSql.execute(
          c,
          "UPDATE payment_session SET called_at = now() - interval '1 day' WHERE tenant_id IN (?, ?)",
          s.tenant(),
          b.tenant());
    }
    int calls = payMongo.calls().size();
    var before = List.of(stored(s.tenant()), stored(b.tenant()));
    var rosa = s.rosa();

    String said = refusal(rosa.token(), s.ben().thousand());
    assertEquals(said, refusal(rosa.token(), b.rosa().thousand()));
    assertEquals(said, refusal(rosa.token(), Long.MAX_VALUE));
    assertEquals(said, refusal("A".repeat(22), rosa.thousand()));
    for (String dead :
        List.of("status = 'blocked'", "status = 'active', token_expires_at = now() - interval '1 day'")) {
      OnlineApi.offer(rosa.token(), rosa.thousand()).then().statusCode(200);
      try (Connection c = source.getConnection()) {
        TestSql.execute(c, "UPDATE reseller SET " + dead + " WHERE id = ?", rosa.id());
      }
      assertEquals(said, refusal(rosa.token(), rosa.thousand()), dead);
      try (Connection c = source.getConnection()) {
        TestSql.execute(
            c,
            "UPDATE reseller SET status = 'active', token_expires_at = now() + interval '9 days'"
                + " WHERE id = ?",
            rosa.id());
      }
    }
    assertEquals(before, List.of(stored(s.tenant()), stored(b.tenant())));
    assertEquals(calls, payMongo.calls().size());
  }

  /** The one 404 of every operation of a link on the online payment of this order. */
  private static String refusal(String token, long order) {
    Set<String> said = new TreeSet<>();
    for (var answer :
        List.of(
            OnlineApi.offer(token, order),
            OnlineApi.pay(token, order),
            OnlineApi.check(token, order)))
      said.add(answer.then().statusCode(404).extract().asString());
    assertEquals(1, said.size(), said.toString());
    return said.iterator().next();
  }

  /** What a business has of online payments, and its audit log. */
  private List<Object> stored(long tenant) throws SQLException {
    try (Connection c = source.getConnection()) {
      return List.of(
          OnlineFixtures.connections(c, tenant),
          TestSql.rows(
              c, "SELECT * FROM payment_session WHERE tenant_id = ? ORDER BY id", tenant),
          PaymentApi.stored(c, tenant),
          AuditRows.entries(c, tenant));
    }
  }
}
