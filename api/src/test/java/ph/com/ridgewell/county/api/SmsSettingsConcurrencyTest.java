package ph.com.ridgewell.county.api;

import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static ph.com.ridgewell.county.semaphore.FakeSemaphore.key;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ph.com.ridgewell.county.semaphore.FakeSemaphore;

/**
 * Requests of one business that connect or disconnect its Semaphore account, or switch a reseller's
 * texts, at the same moment as another change of the same (plan PI19, C-C1, C-W1, 3.6).
 */
@QuarkusTest
class SmsSettingsConcurrencyTest {
  FakeSemaphore semaphore;
  @Inject AgroalDataSource source;

  @BeforeEach
  void semaphoreKnowsEveryKey() {
    semaphore.reset();
  }

  @Test
  @TestSecurity(
      user = "sms-at-once",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-at-once")})
  void twoKeysConnectedAtOnceLeaveOneConnectionAndTheOtherEnded() throws Exception {
    long tenant;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "sms-at-once");
    }
    var answers =
        BlockedRequest.whileHeldByAll(
            source,
            holder ->
                TestSql.rows(holder, "SELECT id FROM business WHERE id = ? FOR UPDATE", tenant),
            true,
            List.of(
                () -> SmsApi.connect(key('a'), "ROSA"), () -> SmsApi.connect(key('b'), "NENA")));
    assertEquals(List.of(200, 200), answers.stream().map(answer -> answer.statusCode()).toList());

    try (Connection c = source.getConnection()) {
      var stored = SmsFixtures.connections(c, tenant);
      assertEquals(2, stored.size());
      assertNotNull(stored.getFirst().get("ended_at"));
      assertNull(stored.getFirst().get("key_sealed"));
      assertNull(stored.getLast().get("ended_at"));
      assertNotNull(stored.getLast().get("key_sealed"));
      var first = stored.getFirst().get("sender_name");
      assertEquals(
          List.of(
              "sms_sender_name null -> " + first,
              "sms_sender_name " + first + " -> " + stored.getLast().get("sender_name")),
          changes(c, tenant));
    }
  }

  /**
   * A disconnect that read the account before it had the business would end the one already replaced,
   * answer that none is connected and leave the new one in use with its key.
   */
  @Test
  @TestSecurity(
      user = "sms-ends-at-once",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-ends-at-once")})
  void aDisconnectDuringAReplacementEndsTheConnectionThatReplaced() throws Exception {
    long tenant;
    try (Connection c = source.getConnection()) {
      tenant = TestOwners.createBusiness(c, "sms-ends-at-once");
    }
    SmsApi.connect(key('a')).then().statusCode(200);

    BlockedRequest.whileHeld(
            source, holder -> replaceConnection(holder, tenant), true, SmsApi::disconnect)
        .then()
        .statusCode(200)
        .body("connected", is(false));

    try (Connection c = source.getConnection()) {
      var stored = SmsFixtures.connections(c, tenant);
      assertEquals(2, stored.size());
      for (var each : stored) {
        assertNotNull(each.get("ended_at"), "An account is in use after a disconnect");
        assertNull(each.get("key_sealed"));
      }
    }
  }

  /** What connecting another key writes under the business, in the holder's open transaction. */
  private static void replaceConnection(Connection holder, long tenant) throws SQLException {
    TestSql.rows(holder, "SELECT id FROM business WHERE id = ? FOR UPDATE", tenant);
    TestSql.execute(
        holder,
        "UPDATE sms_connection SET ended_at = now(), key_sealed = NULL WHERE tenant_id = ?",
        tenant);
    String ref = UUID.randomUUID().toString().substring(0, 22);
    TestSql.execute(holder, SmsFixtures.CONNECTION, tenant, ref, "v1.none.none", null);
  }

  /** A switch writes every column of the reseller, so it reads them once nobody else writes them. */
  @Test
  @TestSecurity(
      user = "sms-switch-at-once",
      roles = {"user"})
  @OidcSecurity(claims = {@Claim(key = "sub", value = "sms-switch-at-once")})
  void aSwitchDuringAnEditAndABlockOfTheResellerKeepsBoth() throws Exception {
    long rosa;
    try (Connection c = source.getConnection()) {
      rosa = PaymentShop.make(c, "sms-switch-at-once").rosa().id();
    }

    BlockedRequest.whileHeld(
            source,
            holder ->
                TestSql.execute(
                    holder,
                    "UPDATE reseller SET name = 'Rosa B', status = 'blocked' WHERE id = ?",
                    rosa),
            true,
            () -> SmsApi.start(rosa))
        .then()
        .statusCode(200)
        .body("name", is("Rosa B"))
        .body("status", is("blocked"))
        .body("sms", is(true));

    try (Connection c = source.getConnection()) {
      var stored = TestSql.one(c, "SELECT name, status, sms FROM reseller WHERE id = ?", rosa);
      assertEquals(
          List.of("Rosa B", "blocked", true),
          List.of(stored.get("name"), stored.get("status"), stored.get("sms")));
    }
  }

  private static List<String> changes(Connection c, long tenant) throws SQLException {
    List<String> changes = new ArrayList<>();
    for (var entry : AuditRows.entries(c, tenant))
      changes.addAll(AuditRows.changes(c, AuditRows.id(entry, "id")));
    return changes;
  }
}
