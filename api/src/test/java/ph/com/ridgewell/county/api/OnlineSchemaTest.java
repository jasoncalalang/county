package ph.com.ridgewell.county.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ph.com.ridgewell.county.api.OnlineFixtures.CONNECTION;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Online payments as stored (plan PI17, A-M2): what the database refuses whoever asks. */
@QuarkusTest
class OnlineSchemaTest {
  private static final String SEALED = "v1.none.none";
  private static final String ENDED = "2027-01-02T00:00:00Z";

  @Inject AgroalDataSource source;

  private static void refused(Connection c, String rule, String sql, Object... args) {
    var refusal = assertThrows(SQLException.class, () -> TestSql.execute(c, sql, args), sql);
    assertTrue(refusal.getMessage().contains(rule), "refused by another rule: " + refusal);
  }

  private static long business(Connection c) throws SQLException {
    TestSql.requireTable(c, "payment_connection");
    return TestOwners.createBusiness(c, "online-schema-" + UUID.randomUUID());
  }

  private static String hook() {
    return UUID.randomUUID().toString().replace("-", "").substring(0, 22);
  }

  private static void stored(Connection c, Object... args) throws SQLException {
    assertEquals(1, TestSql.execute(c, CONNECTION, args));
  }

  @Test
  void aBusinessHasOneConnectionThatIsNotEndedAndAnyNumberThatAre() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = business(c);
      stored(c, tenant, hook(), SEALED, null);
      refused(c, "payment_connection_current", CONNECTION, tenant, hook(), SEALED, null);
      stored(c, tenant, hook(), null, ENDED);
      stored(c, tenant, hook(), null, ENDED);
      stored(c, business(c), hook(), SEALED, null);
    }
  }

  // T24
  @Test
  void anEndedConnectionHasNoKeyAndOneNotEndedHasOne() throws SQLException {
    try (Connection c = source.getConnection()) {
      long tenant = business(c);
      refused(c, "payment_connection_key_check", CONNECTION, tenant, hook(), SEALED, ENDED);
      refused(c, "payment_connection_key_check", CONNECTION, tenant, hook(), null, null);
      stored(c, tenant, hook(), SEALED, null);
      refused(
          c, "payment_connection_key_check",
          "UPDATE payment_connection SET ended_at = now() WHERE tenant_id = ?", tenant);
      assertEquals(
          1,
          TestSql.execute(
              c,
              "UPDATE payment_connection SET ended_at = now(), key_sealed = NULL WHERE"
                  + " tenant_id = ?",
              tenant));
    }
  }

  // T4: the hook alone says whose event it is.
  @Test
  void aHookIsOfOneConnectionOfAllBusinessesAlsoOfAnEndedOne() throws SQLException {
    try (Connection c = source.getConnection()) {
      String hook = hook();
      stored(c, business(c), hook, null, ENDED);
      refused(c, "payment_connection_hook_unique", CONNECTION, business(c), hook, SEALED, null);
    }
  }

  @Test
  void aConnectionIsOfABusinessThatExists() throws SQLException {
    try (Connection c = source.getConnection()) {
      business(c);
      refused(
          c, "payment_connection_tenant_id_fkey",
          CONNECTION, Long.MAX_VALUE, hook(), SEALED, null);
    }
  }
}
