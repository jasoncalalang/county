package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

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

/** Requests of one business that connect at the same moment (plan PI17, A-K1). */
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
