package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.paymongo.FakePayMongo;

/**
 * Requests of one business that connect, disconnect or pay at the same moment (plan PI17, A-K1,
 * A-K2, B-P2c).
 */
@QuarkusTest
class OnlineConcurrencyTest {
  FakePayMongo payMongo;
  @Inject AgroalDataSource source;

  @Test
  @TestSecurity(
      user = "online-at-once",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-at-once")})
  void twoKeysConnectedAtOnceLeaveOneConnectionAndTheOtherEnded() throws Exception {
    payMongo.reset();
    long tenant;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "online-at-once");
    }
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            holder ->
                TestSql.rows(holder, "SELECT id FROM business WHERE id = ? FOR UPDATE", tenant),
            true,
            List.of(
                () -> OnlineApi.connect(OnlineApi.testKey('a')),
                () -> OnlineApi.connect(OnlineApi.testKey('b'))));
    assertEquals(
        List.of(200, 200), answers.stream().map(answer -> answer.statusCode()).toList());
    assertEquals(2, payMongo.calls().size());

    try (Connection c = source.getConnection()) {
      var stored = OnlineFixtures.connections(c, tenant);
      assertEquals(2, stored.size());
      assertNotNull(stored.getFirst().get("ended_at"));
      assertNull(stored.getFirst().get("key_sealed"));
      assertNull(stored.getLast().get("ended_at"));
      assertNotNull(stored.getLast().get("key_sealed"));
      assertEquals(
          List.of("online_payments_mode null -> test", "online_payments_mode test -> test"),
          changes(c, tenant));
    }
  }

  /**
   * A disconnect that read the connection before it had the business would end the one already
   * replaced, answer "none" and leave the new one in use with its key (T24).
   */
  @Test
  @TestSecurity(
      user = "online-ends-at-once",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-ends-at-once")})
  void aDisconnectDuringAReplacementEndsTheConnectionThatReplaced() throws Exception {
    payMongo.reset();
    long tenant;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "online-ends-at-once");
    }
    OnlineApi.connect(OnlineApi.testKey('a')).then().statusCode(200);

    var answer =
        BlockedRequest.whileHeld(
            source, holder -> replaceConnection(holder, tenant), true, OnlineApi::disconnect);

    assertEquals(200, answer.statusCode());
    assertEquals("none", answer.jsonPath().getString("state"));
    try (Connection c = source.getConnection()) {
      var stored = OnlineFixtures.connections(c, tenant);
      assertEquals(2, stored.size());
      assertTrue(
          stored.stream().allMatch(each -> each.get("ended_at") != null),
          "A connection is still in use after a disconnect that answered none");
      assertTrue(stored.stream().allMatch(each -> each.get("key_sealed") == null));
    }
  }

  /** Behind a holder of the reseller, as every press is (B-P2c, T16). */
  @Test
  @TestSecurity(
      user = "online-pay-at-once",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "online-pay-at-once")})
  void twoPressesAtOnceMakeOneSession() throws Exception {
    PaymentShop s;
    try (Connection c = source.getConnection()) {
      s = PaymentShop.make(c, "online-pay-at-once");
    }
    var rosa = s.rosa();
    OnlineApi.connect(OnlineApi.testKey('a')).then().statusCode(200);
    payMongo.reset();
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            holder ->
                TestSql.rows(holder, "SELECT id FROM reseller WHERE id = ? FOR UPDATE", rosa.id()),
            true,
            List.of(
                () -> OnlineApi.pay(rosa.token(), rosa.thousand()),
                () -> OnlineApi.pay(rosa.token(), rosa.thousand())));
    assertEquals(1, payMongo.calls().size(), payMongo.calls().toString());
    try (Connection c = source.getConnection()) {
      var stored = OnlineFixtures.sessions(c, rosa.thousand());
      assertEquals(1, stored.size());
      for (var answer : answers)
        if (answer.statusCode() == 200)
          assertEquals(stored.getFirst().get("checkout_url"), answer.path("checkoutUrl"));
        else answer.then().statusCode(409).body("detail", containsString("is in progress"));
      assertTrue(answers.stream().anyMatch(answer -> answer.statusCode() == 200));
    }
  }

  /** What connecting another key writes under the business, in the holder's open transaction. */
  private static void replaceConnection(Connection holder, long tenant) throws SQLException {
    TestSql.rows(holder, "SELECT id FROM business WHERE id = ? FOR UPDATE", tenant);
    TestSql.execute(
        holder,
        "UPDATE payment_connection SET ended_at = now(), key_sealed = NULL WHERE tenant_id = ?",
        tenant);
    TestSql.execute(
        holder, OnlineFixtures.CONNECTION, tenant, "replaces".repeat(2), "v1.none.none", null);
  }

  private static List<String> changes(Connection c, long tenant) throws SQLException {
    return AuditRows.entries(c, tenant).stream()
        .flatMap(
            entry -> {
              try {
                return AuditRows.changes(c, AuditRows.id(entry, "id")).stream();
              } catch (SQLException e) {
                throw new AssertionError(e);
              }
            })
        .toList();
  }
}
